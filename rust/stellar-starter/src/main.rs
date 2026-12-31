//! Native starter for Stellar (`libstellar.so`).
//!
//! Replaces the old `manager/src/main/jni/starter.cpp`. It validates the
//! caller, kills a stale `stellar_server`, resolves the manager APK and forks
//! `app_process` to run `roro.stellar.server.StellarService`.

use std::ffi::{CStr, CString};
use std::fs;
use std::io::Write;
use std::os::raw::{c_char, c_int, c_void};
use std::path::Path;
use std::process::exit;
use std::ptr;
use std::sync::OnceLock;

use stellar_starter::{
    abi_dir_name, apk_from_native_lib_path, build_app_process_args, is_pid_dir, is_server_cmdline,
    parse_apk_arg, parse_pm_path_output, APP_PROCESS, EXIT_FATAL_APP_PROCESS,
    EXIT_FATAL_BINDER_BLOCKED_BY_SELINUX, EXIT_FATAL_FORK, EXIT_FATAL_PM_PATH,
    EXIT_FATAL_SET_CLASSPATH, EXIT_FATAL_UID, PACKAGE_NAME, SERVER_CLASS_PATH, SERVER_NAME,
};

#[cfg(target_os = "android")]
#[link(name = "log")]
extern "C" {
    fn __android_log_print(
        prio: c_int,
        tag: *const c_char,
        fmt: *const c_char,
        ...
    ) -> c_int;
}

fn logd(msg: &str) {
    #[cfg(target_os = "android")]
    unsafe {
        if let Ok(cmsg) = CString::new(msg) {
            let tag = b"Stellar\0";
            let fmt = b"%s\0";
            __android_log_print(
                4,
                tag.as_ptr() as *const c_char,
                fmt.as_ptr() as *const c_char,
                cmsg.as_ptr(),
            );
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        eprintln!("{msg}");
    }
}

fn android_prop(name: &str) -> String {
    #[cfg(target_os = "android")]
    unsafe {
        let Ok(cname) = CString::new(name) else {
            return String::new();
        };
        let mut buf = [0 as c_char; libc::PROP_VALUE_MAX as usize + 1];
        let len = libc::__system_property_get(cname.as_ptr(), buf.as_mut_ptr());
        if len <= 0 {
            return String::new();
        }
        let bytes: Vec<u8> = buf[..len as usize].iter().map(|&c| c as u8).collect();
        String::from_utf8_lossy(&bytes).into_owned()
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = name;
        String::new()
    }
}

fn api_level() -> i32 {
    android_prop("ro.build.version.sdk")
        .trim()
        .parse()
        .unwrap_or(0)
}

type GetconFn = unsafe extern "C" fn(*mut *mut c_char) -> c_int;
type CheckAccessFn = unsafe extern "C" fn(
    *const c_char,
    *const c_char,
    *const c_char,
    *const c_char,
    *mut c_void,
) -> c_int;
type FreeconFn = unsafe extern "C" fn(*mut c_char);

struct Selinux {
    getcon: Option<GetconFn>,
    selinux_check_access: Option<CheckAccessFn>,
    freecon: Option<FreeconFn>,
}

static SELINUX: OnceLock<Selinux> = OnceLock::new();

unsafe extern "C" fn fallback_getcon(context: *mut *mut c_char) -> c_int {
    let mut buf = vec![0u8; 4096];
    let path = b"/proc/self/attr/current\0";
    let fd = libc::open(path.as_ptr() as *const c_char, libc::O_RDONLY | libc::O_CLOEXEC);
    if fd < 0 {
        *context = ptr::null_mut();
        return -1;
    }
    let mut total = 0usize;
    loop {
        let n = libc::read(
            fd,
            buf.as_mut_ptr().add(total) as *mut c_void,
            buf.len() - 1 - total,
        );
        if n < 0 {
            if std::io::Error::last_os_error().raw_os_error() == Some(libc::EINTR) {
                continue;
            }
            break;
        }
        if n == 0 {
            break;
        }
        total += n as usize;
        if total >= buf.len() - 1 {
            break;
        }
    }
    libc::close(fd);
    while total > 0 && (buf[total - 1] == 0 || buf[total - 1] == b'\n') {
        total -= 1;
    }
    if total == 0 {
        *context = ptr::null_mut();
        return 0;
    }
    let mem = libc::malloc(total + 1) as *mut u8;
    if mem.is_null() {
        *context = ptr::null_mut();
        return -1;
    }
    ptr::copy_nonoverlapping(buf.as_ptr(), mem, total);
    *mem.add(total) = 0;
    *context = mem as *mut c_char;
    0
}

unsafe extern "C" fn fallback_freecon(con: *mut c_char) {
    libc::free(con as *mut c_void);
}

fn selinux() -> &'static Selinux {
    SELINUX.get_or_init(|| {
        let mut se = Selinux {
            getcon: None,
            selinux_check_access: None,
            freecon: None,
        };

        let has_selinux = Path::new("/system/lib/libselinux.so").exists()
            || Path::new("/system/lib64/libselinux.so").exists();
        if !has_selinux {
            return se;
        }

        unsafe {
            let handle = libc::dlopen(
                b"libselinux.so\0".as_ptr() as *const c_char,
                libc::RTLD_LAZY | libc::RTLD_LOCAL,
            );
            if handle.is_null() {
                return se;
            }
            let sym = |name: &[u8]| libc::dlsym(handle, name.as_ptr() as *const c_char);
            let getcon = sym(b"getcon\0");
            let check = sym(b"selinux_check_access\0");
            let freecon = sym(b"freecon\0");
            if !getcon.is_null() {
                se.getcon = Some(std::mem::transmute::<*mut c_void, GetconFn>(getcon));
            }
            if !check.is_null() {
                se.selinux_check_access =
                    Some(std::mem::transmute::<*mut c_void, CheckAccessFn>(check));
            }
            if !freecon.is_null() {
                se.freecon = Some(std::mem::transmute::<*mut c_void, FreeconFn>(freecon));
            }
        }
        se
    })
}

fn getcon() -> Option<CString> {
    let se = selinux();
    let f = se.getcon.unwrap_or(fallback_getcon);
    let mut ptr: *mut c_char = ptr::null_mut();
    let rc = unsafe { f(&mut ptr) };
    if rc != 0 || ptr.is_null() {
        return None;
    }
    let ctx = unsafe { CStr::from_ptr(ptr) }.to_owned();
    let free = se.freecon.unwrap_or(fallback_freecon);
    unsafe { free(ptr) };
    Some(ctx)
}

fn check_access(scon: &CStr, tcon: &CStr, class: &CStr, perm: &CStr) -> i32 {
    let se = selinux();
    match se.selinux_check_access {
        Some(f) => unsafe {
            f(
                scon.as_ptr(),
                tcon.as_ptr(),
                class.as_ptr(),
                perm.as_ptr(),
                ptr::null_mut(),
            )
        },
        None => 0,
    }
}

fn check_selinux(scon: &CStr, tcon: &CStr, class: &CStr, perm: &CStr) -> i32 {
    let res = check_access(scon, tcon, class, perm);
    if cfg!(debug_assertions) || res != 0 {
        println!(
            "selinux_check_access {} {} {} {}: {}",
            scon.to_string_lossy(),
            tcon.to_string_lossy(),
            class.to_string_lossy(),
            perm.to_string_lossy(),
            res
        );
        let _ = std::io::stdout().flush();
    }
    res
}

fn switch_cgroup(cgroup: &str, pid: i32) -> bool {
    let path = format!("{cgroup}/cgroup.procs");
    let Ok(cpath) = CString::new(path) else {
        return false;
    };
    unsafe {
        if libc::access(cpath.as_ptr(), libc::F_OK) != 0 {
            return false;
        }
        let fd = libc::open(
            cpath.as_ptr(),
            libc::O_WRONLY | libc::O_APPEND | libc::O_CLOEXEC,
        );
        if fd == -1 {
            return false;
        }
        let data = format!("{pid}\n");
        let n = libc::write(fd, data.as_ptr() as *const c_void, data.len());
        libc::close(fd);
        n == data.len() as isize
    }
}

fn switch_cgroup_best_effort() {
    let pid = unsafe { libc::getpid() };
    for cg in ["/acct", "/dev/cg2_bpf", "/sys/fs/cgroup"] {
        if switch_cgroup(cg, pid) {
            println!("切换 cgroup 成功，cgroup 位于 {cg}");
            return;
        }
    }
    if android_prop("ro.config.per_app_memcg") != "false"
        && !android_prop("ro.config.per_app_memcg").is_empty()
        && switch_cgroup("/dev/memcg/apps", pid)
    {
        println!("切换 cgroup 成功，cgroup 位于 /dev/memcg/apps");
        return;
    }
    println!("警告：无法切换 cgroup");
    let _ = std::io::stdout().flush();
}

fn switch_mnt_ns(pid: i32) -> i32 {
    let path = format!("/proc/{pid}/ns/mnt");
    let Ok(cpath) = CString::new(path) else {
        return -1;
    };
    unsafe {
        // 直接 open + setns(CLONE_NEWNS)：root 下不应被 access(R_OK) 的
        // 权限检查误判；切到 init 的全局挂载命名空间后，服务端和
        // newProcess 子进程才能看到完整的 /data（包括 /data/local/tmp）。
        let fd = libc::open(cpath.as_ptr(), libc::O_RDONLY | libc::O_CLOEXEC);
        if fd < 0 {
            return -1;
        }
        let res = libc::setns(fd, libc::CLONE_NEWNS);
        libc::close(fd);
        res
    }
}

fn check_selinux_binder() {
    let Some(context) = getcon() else {
        return;
    };
    let scon = CString::new("u:r:untrusted_app:s0").unwrap();
    let class = CString::new("binder").unwrap();
    let call = CString::new("call").unwrap();
    let transfer = CString::new("transfer").unwrap();

    let mut res = 0;
    res |= check_selinux(&scon, &context, &class, &call);
    res |= check_selinux(&scon, &context, &class, &transfer);

    if res != 0 {
        eprintln!(
            "错误：SELinux 阻止了应用通过 binder 连接（{}）",
            context.to_string_lossy()
        );
        exit(EXIT_FATAL_BINDER_BLOCKED_BY_SELINUX);
    }
}

fn find_and_kill_existing_servers() -> bool {
    let self_pid = unsafe { libc::getpid() };
    let mut found = false;
    let Ok(entries) = fs::read_dir("/proc") else {
        return false;
    };
    for entry in entries.flatten() {
        let name = entry.file_name();
        let Some(name) = name.to_str() else {
            continue;
        };
        if !is_pid_dir(name) {
            continue;
        }
        let Ok(pid) = name.parse::<i32>() else {
            continue;
        };
        if pid == self_pid {
            continue;
        }
        let cmdline = match fs::read(format!("/proc/{pid}/cmdline")) {
            Ok(data) => data,
            Err(_) => continue,
        };
        if !is_server_cmdline(&cmdline) {
            continue;
        }
        found = true;
        println!("终止现有服务 (PID: {pid})");
        let _ = std::io::stdout().flush();
        let rc = unsafe { libc::kill(pid, libc::SIGKILL) };
        if rc == 0 {
            println!("已终止进程 {pid}");
        } else {
            let err = std::io::Error::last_os_error();
            if err.raw_os_error() == Some(libc::EPERM) {
                // 现有服务可能由 Root / 其他 SELinux 域启动，当前 ADB 身份无法终止。
                // 跳过它继续启动新服务，避免整个无线调试启动流程直接失败。
                println!("警告：无法终止进程 {pid}（权限不足），跳过");
            } else if err.raw_os_error() != Some(libc::ESRCH) {
                println!("警告：终止进程 {pid} 失败");
            }
        }
    }
    found
}

fn pm_path() -> Option<String> {
    let pm = if Path::new("/system/bin/pm").exists() {
        "/system/bin/pm"
    } else {
        "pm"
    };
    let output = std::process::Command::new(pm)
        .arg("path")
        .arg(PACKAGE_NAME)
        .output()
        .ok()?;
    if !output.status.success() {
        return None;
    }
    parse_pm_path_output(&String::from_utf8_lossy(&output.stdout))
}

fn apk_readable(path: &str) -> bool {
    let Ok(cpath) = CString::new(path) else {
        return false;
    };
    unsafe { libc::access(cpath.as_ptr(), libc::R_OK) == 0 }
}

fn resolve_apk_path(mut apk_path: String, argv0: &str) -> String {
    if !apk_path.is_empty() && apk_readable(&apk_path) {
        return apk_path;
    }

    if apk_path.is_empty() || !apk_readable(&apk_path) {
        if let Some(path) = pm_path() {
            apk_path = path;
        }
    }

    if apk_path.is_empty() {
        if let Some(path) = apk_from_native_lib_path(argv0) {
            apk_path = path;
        }
    }

    if apk_path.is_empty() {
        eprintln!("错误：无法获取应用路径");
        exit(EXIT_FATAL_PM_PATH);
    }

    if !apk_readable(&apk_path) {
        eprintln!("错误：无法访问应用文件");
        exit(EXIT_FATAL_PM_PATH);
    }

    apk_path
}

fn run_server(dex_path: &str) {
    let Ok(key) = CString::new("CLASSPATH") else {
        logd("无法设置 CLASSPATH");
        exit(EXIT_FATAL_SET_CLASSPATH);
    };
    let Ok(val) = CString::new(dex_path) else {
        logd("无效的 APK 路径");
        exit(EXIT_FATAL_SET_CLASSPATH);
    };
    if unsafe { libc::setenv(key.as_ptr(), val.as_ptr(), 1) } != 0 {
        logd("无法设置 CLASSPATH");
        exit(EXIT_FATAL_SET_CLASSPATH);
    }

    let args = build_app_process_args(
        dex_path,
        abi_dir_name(),
        SERVER_NAME,
        SERVER_CLASS_PATH,
        cfg!(feature = "debuggable"),
        api_level(),
    );
    logd(&format!(
        "启动 app_process: classpath={} args={:?}",
        dex_path, args
    ));

    let c_args: Vec<CString> = args
        .iter()
        .map(|a| CString::new(a.as_str()).unwrap_or_else(|_| CString::new("").unwrap()))
        .collect();
    let mut ptrs: Vec<*const c_char> = c_args.iter().map(|a| a.as_ptr()).collect();
    ptrs.push(ptr::null());

    unsafe {
        libc::execvp(ptrs[0], ptrs.as_ptr());
    }
    let err = std::io::Error::last_os_error();
    logd(&format!("执行 {APP_PROCESS} 失败: {err}"));
    exit(EXIT_FATAL_APP_PROCESS);
}

fn start_server(dex_path: String) {
    let pid = unsafe { libc::fork() };
    if pid < 0 {
        eprintln!("错误：无法创建进程");
        exit(EXIT_FATAL_FORK);
    }
    if pid == 0 {
        unsafe {
            libc::setsid();
            libc::chdir(b"/\0".as_ptr() as *const c_char);

            // Detach completely from the ADB shell pty so the shell session can
            // finish and the server never writes to a closed descriptor.
            let null_fd = libc::open(b"/dev/null\0".as_ptr() as *const c_char, libc::O_RDWR);
            if null_fd >= 0 {
                libc::dup2(null_fd, 0);
                libc::dup2(null_fd, 1);
                libc::dup2(null_fd, 2);
                if null_fd > 2 {
                    libc::close(null_fd);
                }
            }
            for fd in 3..=1024 {
                libc::close(fd);
            }
        }
        run_server(&dex_path);
    } else {
        println!("stellar_server 进程号为 {pid}");
        println!("stellar_starter 正常退出（退出码 0）");
        let _ = std::io::stdout().flush();
        exit(0);
    }
}

fn main() {
    let args: Vec<String> = std::env::args_os()
        .map(|a| a.to_string_lossy().into_owned())
        .collect();
    let argv0 = args.first().map(String::as_str).unwrap_or("");
    let mut apk_path = parse_apk_arg(&args).unwrap_or_default();

    let uid = unsafe { libc::getuid() };
    if uid != 0 && uid != 2000 {
        eprintln!("错误：权限不足，需要 root 或 adb 权限（uid={uid}）");
        exit(EXIT_FATAL_UID);
    }

    println!("检查权限: {} (uid={uid})", if uid == 0 { "Root" } else { "ADB" });
    let _ = std::io::stdout().flush();

    let _ = selinux();

    if uid == 0 {
        switch_cgroup_best_effort();
        if api_level() >= 29 {
            let res = switch_mnt_ns(1);
            if res == 0 {
                logd("已切换到全局挂载命名空间");
            } else {
                logd("切换全局挂载命名空间失败，保持当前挂载命名空间");
            }
        }
    }

    if uid == 0 {
        check_selinux_binder();
    }

    println!("检查现有服务");
    let _ = std::io::stdout().flush();

    if !find_and_kill_existing_servers() {
        println!("未发现现有服务");
        let _ = std::io::stdout().flush();
    }

    apk_path = resolve_apk_path(apk_path, argv0);

    println!("启动服务进程");
    let _ = std::io::stdout().flush();
    logd("启动服务器");
    start_server(apk_path);
}
