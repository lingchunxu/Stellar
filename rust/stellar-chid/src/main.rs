//! Native privilege-dropping helper for Stellar (`libchid.so`).
//!
//! Replaces the old `manager/src/main/jni/chid.cpp`.

use std::ffi::CString;
use std::os::raw::c_char;
use std::process::exit;
use std::ptr;

use stellar_chid::parse_uidgids;

fn exec_failure(program: &str) {
    let err = std::io::Error::last_os_error();
    let code = err.raw_os_error().unwrap_or(1);
    eprintln!("chid: 执行 {program} 失败，错误: {err}");
    // Match C's `return -errno` from main().
    exit(code.wrapping_neg());
}

fn main() {
    let args: Vec<String> = std::env::args_os()
        .map(|a| a.to_string_lossy().into_owned())
        .collect();

    let myuid = unsafe { libc::getuid() };
    if myuid != 0 && myuid != 2000 {
        eprintln!("chid: uid {myuid} 不允许调用 chid");
        exit(1);
    }

    let (uid, gid, groups) = if args.len() < 2 {
        (0, 0, Vec::new())
    } else {
        parse_uidgids(&args[1])
    };

    if !groups.is_empty() {
        let rc = unsafe { libc::setgroups(groups.len(), groups.as_ptr()) };
        if rc != 0 {
            eprintln!("chid: 设置 groups 失败");
            exit(1);
        }
    }

    if unsafe { libc::setgid(gid) } != 0 || unsafe { libc::setuid(uid) } != 0 {
        eprintln!("chid: 切换 uid 或 gid 时权限被拒绝");
        exit(1);
    }

    println!(
        "chid: 已切换到 uid={}, gid={}",
        unsafe { libc::getuid() },
        unsafe { libc::getgid() }
    );

    if args.len() == 3 {
        let Ok(prog) = CString::new(args[2].as_str()) else {
            exec_failure(&args[2]);
            return;
        };
        let argv = [prog.as_ptr(), ptr::null()];
        unsafe {
            libc::execvp(prog.as_ptr(), argv.as_ptr());
        }
        exec_failure(&args[2]);
    } else if args.len() > 3 {
        let c_args: Vec<CString> = args[2..]
            .iter()
            .map(|a| CString::new(a.as_str()).unwrap_or_else(|_| CString::new("").unwrap()))
            .collect();
        let mut argv: Vec<*const c_char> = c_args.iter().map(|a| a.as_ptr()).collect();
        argv.push(ptr::null());
        unsafe {
            libc::execvp(argv[0], argv.as_ptr());
        }
        exec_failure(&args[2]);
    }

    let shell = CString::new("/system/bin/sh").unwrap();
    let sh = CString::new("sh").unwrap();
    let argv = [sh.as_ptr(), ptr::null()];
    unsafe {
        libc::execvp(shell.as_ptr(), argv.as_ptr());
    }
    eprintln!("chid: 执行 shell 失败");
    exit(1);
}
