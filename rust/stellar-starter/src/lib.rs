//! Pure helpers for the Stellar native starter.
//!
//! Kept free of Android-only syscalls so the argument/path logic can be unit
//! tested on the host. `main.rs` contains the actual process bootstrap.

use std::path::Path;

pub const PACKAGE_NAME: &str = "roro.stellar.manager";
pub const SERVER_NAME: &str = "stellar_server";
pub const SERVER_CLASS_PATH: &str = "roro.stellar.server.StellarService";
pub const APP_PROCESS: &str = "/system/bin/app_process";
pub const CMD_DIR: &str = "/system/bin";

pub const EXIT_FATAL_SET_CLASSPATH: i32 = 3;
pub const EXIT_FATAL_FORK: i32 = 4;
pub const EXIT_FATAL_APP_PROCESS: i32 = 5;
pub const EXIT_FATAL_UID: i32 = 6;
pub const EXIT_FATAL_PM_PATH: i32 = 7;
pub const EXIT_FATAL_KILL: i32 = 9;
pub const EXIT_FATAL_BINDER_BLOCKED_BY_SELINUX: i32 = 10;

/// ABI directory name used inside the APK `lib/` folder.
pub fn abi_dir_name() -> &'static str {
    #[cfg(target_arch = "aarch64")]
    {
        "arm64"
    }
    #[cfg(target_arch = "arm")]
    {
        "arm"
    }
    #[cfg(target_arch = "x86")]
    {
        "x86"
    }
    #[cfg(target_arch = "x86_64")]
    {
        "x86_64"
    }
}

/// Extracts the value of the first `--apk=<path>` argument.
pub fn parse_apk_arg(args: &[String]) -> Option<String> {
    args.iter()
        .find_map(|arg| arg.strip_prefix("--apk="))
        .map(str::to_owned)
}

/// Derives `<apk dir>/lib/<abi>` from the APK path.
///
/// The previous C++ implementation called `dirname(dex_path)` directly on the
/// `std::string::c_str()` buffer and then reused `dex_path` for
/// `-Djava.class.path`. bionic's `dirname` writes a NUL over the last slash,
/// so the JVM received the APK *directory* as its classpath and `app_process`
/// could never find `roro.stellar.server.StellarService`. That is the
/// "等待服务启动超时" failure: the starter printed a PID and exited 0, but the
/// forked server died before registering its Binder.
///
/// This function never mutates `dex_path`; callers keep using the original
/// APK path for the classpath.
pub fn library_path_for(dex_path: &str, abi: &str) -> String {
    let dir = Path::new(dex_path)
        .parent()
        .map(|p| p.to_string_lossy().into_owned())
        .filter(|p| !p.is_empty())
        .unwrap_or_else(|| "/".to_owned());
    format!("{dir}/lib/{abi}")
}

/// Builds the `-Djava.class.path=` VM option without altering the APK path.
pub fn classpath_arg(dex_path: &str) -> String {
    format!("-Djava.class.path={dex_path}")
}

/// Fallback APK lookup from the native library path:
/// `/data/app/.../lib/arm64/libstellar.so` -> `/data/app/.../base.apk`.
pub fn apk_from_native_lib_path(argv0: &str) -> Option<String> {
    let lib_pos = argv0.find("/lib/")?;
    Some(format!("{}/base.apk", &argv0[..lib_pos]))
}

/// Parses the output of `pm path roro.stellar.manager`.
pub fn parse_pm_path_output(output: &str) -> Option<String> {
    output.lines().find_map(|line| {
        let trimmed = line.trim();
        trimmed
            .strip_prefix("package:")
            .map(str::trim)
            .filter(|path| !path.is_empty())
            .map(str::to_owned)
    })
}

/// Builds the full `app_process` argv (including argv[0]).
pub fn build_app_process_args(
    dex_path: &str,
    abi: &str,
    process_name: &str,
    main_class: &str,
    debuggable: bool,
    api_level: i32,
) -> Vec<String> {
    let mut args = vec![
        APP_PROCESS.to_owned(),
        classpath_arg(dex_path),
        format!("-Dstellar.library.path={}", library_path_for(dex_path, abi)),
    ];

    if debuggable {
        if api_level >= 30 {
            args.push("-Xcompiler-option".to_owned());
            args.push("--debuggable".to_owned());
            args.push("-XjdwpProvider:adbconnection".to_owned());
            args.push("-XjdwpOptions:suspend=n,server=y".to_owned());
        } else if api_level >= 28 {
            args.push("-Xcompiler-option".to_owned());
            args.push("--debuggable".to_owned());
            args.push("-XjdwpProvider:internal".to_owned());
            args.push("-XjdwpOptions:transport=dt_android_adb,suspend=n,server=y".to_owned());
        } else {
            args.push("-Xcompiler-option".to_owned());
            args.push("--debuggable".to_owned());
            args.push("-agentlib:jdwp=transport=dt_android_adb,suspend=n,server=y".to_owned());
        }
    }

    args.push(CMD_DIR.to_owned());
    args.push(format!("--nice-name={process_name}"));
    args.push(main_class.to_owned());
    if debuggable {
        args.push("--debug".to_owned());
    }
    args
}

/// Matches a `/proc/<pid>/cmdline` buffer against the server process name.
pub fn is_server_cmdline(cmdline: &[u8]) -> bool {
    let first = cmdline.split(|b| *b == 0).next().unwrap_or(&[]);
    first == SERVER_NAME.as_bytes()
}

/// Returns true when the `/proc` entry name is a positive decimal PID.
pub fn is_pid_dir(name: &str) -> bool {
    !name.is_empty() && name.bytes().all(|b| b.is_ascii_digit())
}

#[cfg(test)]
mod tests {
    use super::*;

    const APK: &str = "/data/app/~~rbLTqbLATweBnXP8QJUUTQ==/roro.stellar.manager-hMfQdSRRVBwWB1LpWgU6kA==/base.apk";

    #[test]
    fn classpath_keeps_full_apk_path() {
        let args = build_app_process_args(APK, "arm64", SERVER_NAME, SERVER_CLASS_PATH, false, 37);
        assert!(args.iter().any(|a| a == &format!("-Djava.class.path={APK}")));
        assert!(args.iter().all(|a| !a.ends_with("roro.stellar.manager-hMfQdSRRVBwWB1LpWgU6kA==")));
    }

    #[test]
    fn library_path_is_sibling_lib_dir() {
        assert_eq!(
            library_path_for(APK, "arm64"),
            "/data/app/~~rbLTqbLATweBnXP8QJUUTQ==/roro.stellar.manager-hMfQdSRRVBwWB1LpWgU6kA==/lib/arm64"
        );
    }

    #[test]
    fn classpath_arg_does_not_clobber_path() {
        let cp = classpath_arg(APK);
        assert_eq!(cp, format!("-Djava.class.path={APK}"));
        // Computing the library path must leave the classpath intact.
        let _ = library_path_for(APK, "arm64");
        assert_eq!(classpath_arg(APK), cp);
        assert!(APK.ends_with("/base.apk"));
    }

    #[test]
    fn app_process_args_layout() {
        let args = build_app_process_args(APK, "arm64", SERVER_NAME, SERVER_CLASS_PATH, false, 37);
        assert_eq!(args[0], "/system/bin/app_process");
        assert_eq!(args[1], format!("-Djava.class.path={APK}"));
        assert_eq!(
            args[2],
            format!("-Dstellar.library.path={}", library_path_for(APK, "arm64"))
        );
        assert_eq!(args[3], "/system/bin");
        assert_eq!(args[4], "--nice-name=stellar_server");
        assert_eq!(args[5], "roro.stellar.server.StellarService");
        assert_eq!(args.len(), 6);
    }

    #[test]
    fn debug_args_include_jdwp() {
        let args = build_app_process_args(APK, "arm64", SERVER_NAME, SERVER_CLASS_PATH, true, 37);
        assert!(args.iter().any(|a| a == "-XjdwpProvider:adbconnection"));
        assert_eq!(args.last().map(String::as_str), Some("--debug"));
    }

    #[test]
    fn parses_apk_argument() {
        let args = vec!["libstellar.so".to_owned(), format!("--apk={APK}")];
        assert_eq!(parse_apk_arg(&args).as_deref(), Some(APK));
        assert_eq!(parse_apk_arg(&["x".to_owned()]), None);
    }

    #[test]
    fn derives_apk_from_native_lib_path() {
        assert_eq!(
            apk_from_native_lib_path(
                "/data/app/~~rbLTqbLATweBnXP8QJUUTQ==/roro.stellar.manager-hMfQdSRRVBwWB1LpWgU6kA==/lib/arm64/libstellar.so"
            )
            .as_deref(),
            Some(APK)
        );
        assert_eq!(apk_from_native_lib_path("/system/bin/app_process"), None);
    }

    #[test]
    fn parses_pm_path_output() {
        assert_eq!(
            parse_pm_path_output(&format!("package:{APK}\n")).as_deref(),
            Some(APK)
        );
        assert_eq!(parse_pm_path_output(""), None);
    }

    #[test]
    fn matches_proc_cmdline() {
        assert!(is_server_cmdline(b"stellar_server\0--apk=x\0"));
        assert!(!is_server_cmdline(b"stellar_server_guard\0"));
        assert!(!is_server_cmdline(b""));
    }

    #[test]
    fn matches_pid_dirs() {
        assert!(is_pid_dir("17228"));
        assert!(!is_pid_dir("self"));
        assert!(!is_pid_dir("12a"));
        assert!(!is_pid_dir(""));
    }
}
