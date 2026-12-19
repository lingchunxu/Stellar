# Stellar Rust core

Rust modules that are migrated from the Android Kotlin/C++ layers of Stellar.

## stellar-log

Native log core used by `stellar_server` through JNI (`roro.stellar.server.util.NativeLog`):

- bounded in-memory ring buffer
- log formatting in the existing `MM-dd HH:mm:ss.SSS L/tag: message` format
- retention time in hours (`0` = keep forever)
- minimum report level used to decide which lines are persisted by the manager

Build (also done automatically by the `:manager:buildRustLog` Gradle task):

```bash
cargo test --manifest-path rust/Cargo.toml --locked
cargo build --release --locked --target aarch64-linux-android \
  --manifest-path rust/stellar-log/Cargo.toml
```

Gradle uses `rust-lld` from the installed Rust toolchain (with the NDK sysroot
library paths) when available, and falls back to the NDK clang linker otherwise.
Only Android Rust targets that are installed via `rustup target add` are built.
