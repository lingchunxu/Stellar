//! Rust JNI implementation of Stellar's ADB pairing crypto (`libadb.so`).
//!
//! Replaces `manager/src/main/jni/adb_pairing.cpp`. The SPAKE2 / HKDF /
//! AES-128-GCM primitives still come from the same BoringSSL static library
//! (`io.github.vvb2060.ndk:boringssl`) so the wireless pairing wire format is
//! byte-for-byte identical to the previous implementation.
#![cfg(target_os = "android")]

use std::ffi::CString;
use std::os::raw::{c_char, c_int, c_void};
use std::ptr;

use jni::objects::{JByteArray, JClass, JObject};
use jni::sys::{jboolean, jbyteArray, jint, jlong, JNI_FALSE, JNI_TRUE};
use jni::{JNIEnv, JavaVM, NativeMethod};

const SPAKE2_MAX_MSG_SIZE: usize = 32;
const SPAKE2_MAX_KEY_SIZE: usize = 64;
const HKDF_KEY_LENGTH: usize = 16;
const SPAKE2_ROLE_ALICE: c_int = 0;
const SPAKE2_ROLE_BOB: c_int = 1;
const JNI_VERSION_1_6: jint = 0x0001_0006;

const CLIENT_NAME: &[u8] = b"adb pair client\0";
const SERVER_NAME: &[u8] = b"adb pair server\0";
const HKDF_INFO: &[u8] = b"adb pairing_auth aes-128-gcm key";

#[link(name = "crypto_static")]
extern "C" {
    fn SPAKE2_CTX_new(
        my_role: c_int,
        my_name: *const u8,
        my_name_len: usize,
        their_name: *const u8,
        their_name_len: usize,
    ) -> *mut c_void;
    fn SPAKE2_CTX_free(ctx: *mut c_void);
    fn SPAKE2_generate_msg(
        ctx: *mut c_void,
        out: *mut u8,
        out_len: *mut usize,
        max_out_len: usize,
        password: *const u8,
        password_len: usize,
    ) -> c_int;
    fn SPAKE2_process_msg(
        ctx: *mut c_void,
        out_key: *mut u8,
        out_key_len: *mut usize,
        max_out_key_len: usize,
        their_msg: *const u8,
        their_msg_len: usize,
    ) -> c_int;
    fn HKDF(
        out_key: *mut u8,
        out_len: usize,
        digest: *const c_void,
        secret: *const u8,
        secret_len: usize,
        salt: *const u8,
        salt_len: usize,
        info: *const u8,
        info_len: usize,
    ) -> c_int;
    fn EVP_sha256() -> *const c_void;
    fn EVP_aead_aes_128_gcm() -> *const c_void;
    fn EVP_AEAD_CTX_new(
        aead: *const c_void,
        key: *const u8,
        key_len: usize,
        tag_len: usize,
    ) -> *mut c_void;
    fn EVP_AEAD_CTX_free(ctx: *mut c_void);
    fn EVP_AEAD_nonce_length(aead: *const c_void) -> usize;
    fn EVP_AEAD_max_overhead(aead: *const c_void) -> usize;
    fn EVP_AEAD_CTX_seal(
        ctx: *const c_void,
        out: *mut u8,
        out_len: *mut usize,
        max_out_len: usize,
        nonce: *const u8,
        nonce_len: usize,
        in_: *const u8,
        in_len: usize,
        ad: *const u8,
        ad_len: usize,
    ) -> c_int;
    fn EVP_AEAD_CTX_open(
        ctx: *const c_void,
        out: *mut u8,
        out_len: *mut usize,
        max_out_len: usize,
        nonce: *const u8,
        nonce_len: usize,
        in_: *const u8,
        in_len: usize,
        ad: *const u8,
        ad_len: usize,
    ) -> c_int;
}

#[link(name = "log")]
extern "C" {
    fn __android_log_print(prio: c_int, tag: *const c_char, fmt: *const c_char, ...) -> c_int;
}

fn log_e(msg: &str) {
    unsafe {
        if let Ok(cmsg) = CString::new(msg) {
            __android_log_print(
                6,
                b"AdbPairClient\0".as_ptr() as *const c_char,
                b"%s\0".as_ptr() as *const c_char,
                cmsg.as_ptr(),
            );
        }
    }
}

struct PairingContext {
    spake2_ctx: *mut c_void,
    msg: Vec<u8>,
    aes_ctx: *mut c_void,
    dec_sequence: u64,
    enc_sequence: u64,
}

impl Drop for PairingContext {
    fn drop(&mut self) {
        unsafe {
            if !self.spake2_ctx.is_null() {
                SPAKE2_CTX_free(self.spake2_ctx);
            }
            if !self.aes_ctx.is_null() {
                EVP_AEAD_CTX_free(self.aes_ctx);
            }
        }
    }
}

fn bytes_of<'a>(env: &JNIEnv<'a>, array: &JByteArray<'a>) -> Option<Vec<u8>> {
    if array.as_raw().is_null() {
        None
    } else {
        env.convert_byte_array(array).ok()
    }
}

fn null_byte_array() -> jbyteArray {
    ptr::null_mut()
}

fn new_byte_array(env: &JNIEnv, data: &[u8]) -> jbyteArray {
    match env.byte_array_from_slice(data) {
        Ok(array) => array.into_raw() as jbyteArray,
        Err(_) => null_byte_array(),
    }
}

unsafe extern "system" fn native_constructor<'local>(
    env: JNIEnv<'local>,
    _class: JObject<'local>,
    is_client: jboolean,
    password: JByteArray<'local>,
) -> jlong {
    let (role, my_name, their_name) = if is_client != 0 {
        (SPAKE2_ROLE_ALICE, CLIENT_NAME, SERVER_NAME)
    } else {
        (SPAKE2_ROLE_BOB, SERVER_NAME, CLIENT_NAME)
    };

    let spake2_ctx = SPAKE2_CTX_new(
        role,
        my_name.as_ptr(),
        my_name.len(),
        their_name.as_ptr(),
        their_name.len(),
    );
    if spake2_ctx.is_null() {
        log_e("无法创建 SPAKE2 上下文。");
        return 0;
    }

    let Some(password) = bytes_of(&env, &password) else {
        log_e("无法读取配对码。");
        SPAKE2_CTX_free(spake2_ctx);
        return 0;
    };

    let mut key = [0u8; SPAKE2_MAX_MSG_SIZE];
    let mut key_size: usize = 0;
    let status = SPAKE2_generate_msg(
        spake2_ctx,
        key.as_mut_ptr(),
        &mut key_size,
        SPAKE2_MAX_MSG_SIZE,
        password.as_ptr(),
        password.len(),
    );
    if status != 1 || key_size == 0 {
        log_e("无法生成 SPAKE2 公钥。");
        SPAKE2_CTX_free(spake2_ctx);
        return 0;
    }

    let ctx = Box::new(PairingContext {
        spake2_ctx,
        msg: key[..key_size.min(SPAKE2_MAX_MSG_SIZE)].to_vec(),
        aes_ctx: ptr::null_mut(),
        dec_sequence: 0,
        enc_sequence: 0,
    });
    Box::into_raw(ctx) as jlong
}

unsafe extern "system" fn native_msg<'local>(
    env: JNIEnv<'local>,
    _obj: JObject<'local>,
    ptr: jlong,
) -> jbyteArray {
    if ptr == 0 {
        return null_byte_array();
    }
    let ctx = &*(ptr as *const PairingContext);
    new_byte_array(&env, &ctx.msg)
}

unsafe extern "system" fn native_init_cipher<'local>(
    env: JNIEnv<'local>,
    _obj: JObject<'local>,
    ptr: jlong,
    their_msg: JByteArray<'local>,
) -> jboolean {
    if ptr == 0 {
        return JNI_FALSE;
    }
    let ctx = &mut *(ptr as *mut PairingContext);
    let Some(their_msg) = bytes_of(&env, &their_msg) else {
        return JNI_FALSE;
    };
    if their_msg.len() > SPAKE2_MAX_MSG_SIZE {
        log_e(&format!(
            "对方消息大小 [{}] 超过最大大小 [{}]。",
            their_msg.len(),
            SPAKE2_MAX_MSG_SIZE
        ));
        return JNI_FALSE;
    }

    let mut key_material = [0u8; SPAKE2_MAX_KEY_SIZE];
    let mut key_material_len: usize = 0;
    let status = SPAKE2_process_msg(
        ctx.spake2_ctx,
        key_material.as_mut_ptr(),
        &mut key_material_len,
        SPAKE2_MAX_KEY_SIZE,
        their_msg.as_ptr(),
        their_msg.len(),
    );
    if status != 1 {
        log_e("无法处理对方的公钥");
        return JNI_FALSE;
    }

    let mut key = [0u8; HKDF_KEY_LENGTH];
    let status = HKDF(
        key.as_mut_ptr(),
        key.len(),
        EVP_sha256(),
        key_material.as_ptr(),
        key_material_len,
        ptr::null(),
        0,
        HKDF_INFO.as_ptr(),
        HKDF_INFO.len(),
    );
    if status != 1 {
        log_e("HKDF 失败");
        return JNI_FALSE;
    }

    let aes_ctx = EVP_AEAD_CTX_new(EVP_aead_aes_128_gcm(), key.as_ptr(), key.len(), 0);
    if aes_ctx.is_null() {
        log_e("创建 EVP_AEAD_CTX 失败");
        return JNI_FALSE;
    }
    if !ctx.aes_ctx.is_null() {
        EVP_AEAD_CTX_free(ctx.aes_ctx);
    }
    ctx.aes_ctx = aes_ctx;
    JNI_TRUE
}

fn nonce_for(sequence: u64, nonce_size: usize) -> Vec<u8> {
    let mut nonce = vec![0u8; nonce_size];
    let seq = sequence.to_le_bytes();
    let n = nonce_size.min(seq.len());
    nonce[..n].copy_from_slice(&seq[..n]);
    nonce
}

unsafe extern "system" fn native_encrypt<'local>(
    env: JNIEnv<'local>,
    _obj: JObject<'local>,
    ptr: jlong,
    input: JByteArray<'local>,
) -> jbyteArray {
    if ptr == 0 {
        return null_byte_array();
    }
    let ctx = &mut *(ptr as *mut PairingContext);
    if ctx.aes_ctx.is_null() {
        return null_byte_array();
    }
    let Some(input) = bytes_of(&env, &input) else {
        return null_byte_array();
    };

    let aead = EVP_aead_aes_128_gcm();
    let overhead = EVP_AEAD_max_overhead(aead);
    let nonce_size = EVP_AEAD_nonce_length(aead);
    let nonce = nonce_for(ctx.enc_sequence, nonce_size);
    let mut out = vec![0u8; input.len() + overhead];
    let mut written: usize = 0;
    let status = EVP_AEAD_CTX_seal(
        ctx.aes_ctx,
        out.as_mut_ptr(),
        &mut written,
        out.len(),
        nonce.as_ptr(),
        nonce.len(),
        input.as_ptr(),
        input.len(),
        ptr::null(),
        0,
    );
    if status == 0 {
        log_e(&format!("加密失败（输入长度={}）", input.len()));
        return null_byte_array();
    }
    ctx.enc_sequence = ctx.enc_sequence.wrapping_add(1);
    new_byte_array(&env, &out[..written])
}

unsafe extern "system" fn native_decrypt<'local>(
    env: JNIEnv<'local>,
    _obj: JObject<'local>,
    ptr: jlong,
    input: JByteArray<'local>,
) -> jbyteArray {
    if ptr == 0 {
        return null_byte_array();
    }
    let ctx = &mut *(ptr as *mut PairingContext);
    if ctx.aes_ctx.is_null() {
        return null_byte_array();
    }
    let Some(input) = bytes_of(&env, &input) else {
        return null_byte_array();
    };

    let aead = EVP_aead_aes_128_gcm();
    let nonce_size = EVP_AEAD_nonce_length(aead);
    let nonce = nonce_for(ctx.dec_sequence, nonce_size);
    let mut out = vec![0u8; input.len()];
    let mut written: usize = 0;
    let status = EVP_AEAD_CTX_open(
        ctx.aes_ctx,
        out.as_mut_ptr(),
        &mut written,
        out.len(),
        nonce.as_ptr(),
        nonce.len(),
        input.as_ptr(),
        input.len(),
        ptr::null(),
        0,
    );
    if status == 0 {
        log_e(&format!("解密失败（输入长度={}）", input.len()));
        return null_byte_array();
    }
    ctx.dec_sequence = ctx.dec_sequence.wrapping_add(1);
    new_byte_array(&env, &out[..written])
}

unsafe extern "system" fn native_destroy(_env: JNIEnv, _obj: JObject, ptr: jlong) {
    if ptr != 0 {
        drop(Box::from_raw(ptr as *mut PairingContext));
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_adb_AdbPairingClient_available(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn JNI_OnLoad(vm: JavaVM, _reserved: *mut c_void) -> jint {
    let mut env = match vm.get_env() {
        Ok(env) => env,
        Err(_) => return -1,
    };

    let class = match env.find_class("roro/stellar/manager/adb/PairingContext") {
        Ok(class) => class,
        Err(_) => return -1,
    };

    let methods = [
        NativeMethod {
            name: "nativeConstructor".into(),
            sig: "(Z[B)J".into(),
            fn_ptr: native_constructor as *mut c_void,
        },
        NativeMethod {
            name: "nativeMsg".into(),
            sig: "(J)[B".into(),
            fn_ptr: native_msg as *mut c_void,
        },
        NativeMethod {
            name: "nativeInitCipher".into(),
            sig: "(J[B)Z".into(),
            fn_ptr: native_init_cipher as *mut c_void,
        },
        NativeMethod {
            name: "nativeEncrypt".into(),
            sig: "(J[B)[B".into(),
            fn_ptr: native_encrypt as *mut c_void,
        },
        NativeMethod {
            name: "nativeDecrypt".into(),
            sig: "(J[B)[B".into(),
            fn_ptr: native_decrypt as *mut c_void,
        },
        NativeMethod {
            name: "nativeDestroy".into(),
            sig: "(J)V".into(),
            fn_ptr: native_destroy as *mut c_void,
        },
    ];

    if env.register_native_methods(class, &methods).is_err() {
        return -1;
    }

    JNI_VERSION_1_6
}
