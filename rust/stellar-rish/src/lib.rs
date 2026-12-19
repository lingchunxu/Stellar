//! Rust JNI implementation of `rikka.rish.RishHost` (`librish.so`).
//!
//! Replaces `manager/src/main/jni/rish.cpp`: starts a process (optionally on a
//! new pty), forwards window-size changes and waits for the exit code.

use std::ffi::CString;
use std::os::raw::{c_char, c_int};

use jni::objects::{JByteArray, JClass, JIntArray};
use jni::sys::{jbyte, jint, jintArray, jlong};
use jni::JNIEnv;

extern "C" {
    fn execvpe(
        file: *const c_char,
        argv: *const *const c_char,
        envp: *const *const c_char,
    ) -> c_int;
}

/// Splits a NUL-separated byte block into at most `count` C strings.
fn unpack_args(block: &[u8], count: usize) -> Vec<CString> {
    let mut out = Vec::with_capacity(count);
    let mut offset = 0usize;
    while out.len() < count && offset < block.len() {
        let rest = &block[offset..];
        let end = rest.iter().position(|b| *b == 0).unwrap_or(rest.len());
        let bytes = &rest[..end];
        out.push(CString::new(bytes).unwrap_or_else(|_| CString::new("").unwrap()));
        offset += end + 1;
    }
    out
}

fn array_bytes(env: &JNIEnv, array: &JByteArray) -> Option<Vec<u8>> {
    if array.as_raw().is_null() {
        None
    } else {
        env.convert_byte_array(array).ok()
    }
}

#[no_mangle]
pub extern "system" fn Java_rikka_rish_RishHost_start<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    arg_block: JByteArray<'local>,
    argc: jint,
    env_block: JByteArray<'local>,
    envc: jint,
    dir_block: JByteArray<'local>,
    tty: jbyte,
    in_fd: jint,
    out_fd: jint,
    err_fd: jint,
) -> jintArray {
    let args_raw = array_bytes(&env, &arg_block).unwrap_or_default();
    let argc = if argc > 0 { argc as usize } else { 0 };
    let args = unpack_args(&args_raw, argc);

    let envs = if envc >= 0 {
        array_bytes(&env, &env_block).map(|raw| unpack_args(&raw, envc as usize))
    } else {
        None
    };

    let dir = array_bytes(&env, &dir_block)
        .and_then(|raw| {
            let end = raw.iter().position(|b| *b == 0).unwrap_or(raw.len());
            CString::new(&raw[..end]).ok()
        })
        .unwrap_or_else(|| CString::new("").unwrap());

    let mut arg_ptrs: Vec<*const c_char> = args.iter().map(|a| a.as_ptr()).collect();
    arg_ptrs.push(std::ptr::null());

    let mut env_ptrs: Vec<*const c_char> = match &envs {
        Some(list) => list.iter().map(|a| a.as_ptr()).collect(),
        None => Vec::new(),
    };
    if envs.is_some() {
        env_ptrs.push(std::ptr::null());
    }

    let mut ptmx: c_int = -1;
    let pid = unsafe {
        if tty != 0 {
            libc::forkpty(
                &mut ptmx,
                std::ptr::null_mut(),
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            )
        } else {
            libc::fork()
        }
    };

    if pid == 0 {
        // Child: only async-signal-safe operations from here on.
        unsafe {
            if tty == 0 {
                if in_fd >= 0 {
                    libc::dup2(in_fd, 0);
                }
                if out_fd >= 0 {
                    libc::dup2(out_fd, 1);
                }
                if err_fd >= 0 {
                    libc::dup2(err_fd, 2);
                }
            }
            if !dir.as_bytes().is_empty() {
                libc::chdir(dir.as_ptr());
            }
            if arg_ptrs.len() > 1 && !arg_ptrs[0].is_null() {
                if envs.is_some() {
                    execvpe(arg_ptrs[0], arg_ptrs.as_ptr(), env_ptrs.as_ptr());
                } else {
                    libc::execvp(arg_ptrs[0], arg_ptrs.as_ptr());
                }
            }
            libc::_exit(127);
        }
    }

    let result = env
        .new_int_array(2)
        .unwrap_or_else(|_| JIntArray::from(jni::objects::JObject::null()));
    if !result.as_raw().is_null() {
        let values: [jint; 2] = [pid, if tty != 0 { ptmx } else { -1 }];
        let _ = env.set_int_array_region(&result, 0, &values);
        return result.into_raw() as jintArray;
    }
    std::ptr::null_mut()
}

#[no_mangle]
pub extern "system" fn Java_rikka_rish_RishHost_setWindowSize(
    _env: JNIEnv,
    _class: JClass,
    fd: jint,
    size: jlong,
) {
    let ws = libc::winsize {
        ws_row: ((size >> 16) & 0xffff) as u16,
        ws_col: (size & 0xffff) as u16,
        ws_xpixel: 0,
        ws_ypixel: 0,
    };
    unsafe {
        libc::ioctl(fd, libc::TIOCSWINSZ, &ws);
    }
}

#[no_mangle]
pub extern "system" fn Java_rikka_rish_RishHost_waitFor(
    _env: JNIEnv,
    _class: JClass,
    pid: jint,
) -> jint {
    let mut status: c_int = 0;
    let rc = unsafe { libc::waitpid(pid, &mut status, 0) };
    if rc < 0 {
        return -1;
    }
    if libc::WIFEXITED(status) {
        libc::WEXITSTATUS(status)
    } else {
        -1
    }
}
