# Stellar Rust core

Rust modules that replace the Android Kotlin/C++ native layers of Stellar.
All of them are built automatically by the `:manager:buildRustNative` Gradle
task and packaged into the manager APK's `lib/<abi>/` directory.

## Crates

| Crate | Output | Purpose |
|-------|--------|---------|
| `stellar-log` | `libstellar_log.so` | JNI log core used by `stellar_server` (`roro.stellar.server.util.NativeLog`): bounded ring buffer, retention time, report level, formatting |
| `stellar-starter` | `libstellar.so` | Native starter executable: permission check, SELinux/cgroup setup, stale `stellar_server` cleanup, APK path resolution, `app_process` fork/exec |
| `stellar-chid` | `libchid.so` | Privilege-dropping helper executable (`chid <uidgids> <command...>`) |
| `stellar-rish` | `librish.so` | JNI host for `rikka.rish.RishHost` (`start`, `setWindowSize`, `waitFor`) |
| `stellar-adb` | `libadb.so` | JNI ADB pairing crypto (`roro.stellar.manager.adb.PairingContext`, `AdbPairingClient.available`); links the BoringSSL static library from `io.github.vvb2060.ndk:boringssl` |
| `stellar-core` | `libstellar_core.so` | JNI bridge (`roro.stellar.manager.nativecore.StellarNative`) for non-framework manager logic: ADB wire framing/checksums, TCP port probing/selection/blacklist, release JSON & version parsing, pinyin search, environment queries, pairing packet headers |

## Starter bug fix

The old C++ starter computed the library directory with
`dirname(dex_path)` directly on the APK path buffer and then passed the same
`dex_path` to `-Djava.class.path=`. bionic's `dirname` writes a NUL over the
last slash, so `app_process` received the APK *directory* as its classpath,
failed to find `roro.stellar.server.StellarService`, and the manager timed out
with "等待服务启动超时". `stellar-starter` derives the library path with
`Path::parent()` and never mutates the APK path; the child process also
redirects stdin/stdout/stderr to `/dev/null` and closes inherited descriptors
so it is fully detached from the ADB shell session.

## Build

```bash
# Host tests (Android-only crates compile to an empty stub on the host)
cargo test --manifest-path rust/Cargo.toml --locked

# Cross-compile all native components for an installed Android Rust target
cargo build --release --locked --workspace \
  --manifest-path rust/Cargo.toml --target aarch64-linux-android
```

Gradle sets the NDK clang linker
(`CARGO_TARGET_<TRIPLE>_LINKER`) and passes
`RUSTFLAGS="-L native=<extracted BoringSSL prefab dir>"` automatically.
Only Android Rust targets that are installed via `rustup target add` are built.
