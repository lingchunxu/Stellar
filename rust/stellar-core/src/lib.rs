//! Rust core logic for the Stellar manager (`libstellar_core.so`).
//!
//! Everything here is pure logic or plain OS networking that does not need
//! Android framework APIs: ADB wire framing, port probing/selection, release
//! JSON parsing, pinyin search, environment queries and pairing packet headers.
//! Android-only glue (Compose UI, KeyStore, NsdManager, Binder, Room) stays in
//! Kotlin.

use std::ffi::CStr;
#[cfg(target_os = "android")]
use std::ffi::CString;
use std::net::{TcpStream, ToSocketAddrs};
use std::os::raw::c_int;
#[cfg(target_os = "android")]
use std::os::raw::c_char;
use std::ptr;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use jni::objects::{JByteArray, JClass, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jbyteArray, jint, jintArray, jobjectArray, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use serde::Deserialize;
use num_bigint::BigUint;
use num_traits::ToPrimitive;

// ---------------------------------------------------------------------------
// ADB wire protocol
// ---------------------------------------------------------------------------

pub fn adb_checksum(data: &[u8]) -> i32 {
    data.iter()
        .fold(0i32, |acc, b| acc.wrapping_add(*b as i32))
}

pub fn adb_encode_message(command: i32, arg0: i32, arg1: i32, data: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(24 + data.len());
    out.extend_from_slice(&command.to_le_bytes());
    out.extend_from_slice(&arg0.to_le_bytes());
    out.extend_from_slice(&arg1.to_le_bytes());
    out.extend_from_slice(&(data.len() as i32).to_le_bytes());
    out.extend_from_slice(&adb_checksum(data).to_le_bytes());
    out.extend_from_slice(&(!command).to_le_bytes());
    out.extend_from_slice(data);
    out
}

pub fn adb_decode_header(header: &[u8]) -> Option<[i32; 6]> {
    if header.len() < 24 {
        return None;
    }
    let mut values = [0i32; 6];
    for (i, value) in values.iter_mut().enumerate() {
        let start = i * 4;
        *value = i32::from_le_bytes([
            header[start],
            header[start + 1],
            header[start + 2],
            header[start + 3],
        ]);
    }
    Some(values)
}

pub fn adb_validate_message(command: i32, data_length: i32, data_crc: i32, magic: i32, data: &[u8]) -> bool {
    command == !magic && (data_length == 0 || adb_checksum(data) == data_crc)
}

// ---------------------------------------------------------------------------
// Port probing and selection
// ---------------------------------------------------------------------------

pub fn is_port_reachable(host: &str, port: i32, timeout_ms: i32) -> bool {
    if !(1..=65535).contains(&port) {
        return false;
    }
    let timeout = Duration::from_millis(timeout_ms.max(1) as u64);
    let Ok(addrs) = (host, port as u16).to_socket_addrs() else {
        return false;
    };
    for addr in addrs {
        if TcpStream::connect_timeout(&addr, timeout).is_ok() {
            return true;
        }
    }
    false
}

pub fn wait_for_port(host: &str, port: i32, timeout_ms: i32, interval_ms: i32) -> bool {
    if !(1..=65535).contains(&port) {
        return false;
    }
    let timeout = Duration::from_millis(timeout_ms.max(0) as u64);
    let interval = Duration::from_millis(interval_ms.max(1) as u64);
    let start = Instant::now();
    loop {
        if is_port_reachable(host, port, 300) {
            return true;
        }
        if start.elapsed() >= timeout {
            return false;
        }
        std::thread::sleep(interval);
    }
}

pub const BLACKLIST_PORTS: &[i32] = &[
    5555, 5556, 5557, 5558, 5559, 5037, 8080, 8888, 9999, 6666, 7777, 1234, 4444, 3389, 22, 23,
    21, 80, 443, 3306, 5432, 27017, 6379,
];

pub fn is_port_blacklisted(port: i32) -> bool {
    BLACKLIST_PORTS.contains(&port)
}

struct SimpleRng(u64);

impl SimpleRng {
    fn new() -> Self {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos() as u64)
            .unwrap_or(0x9e3779b97f4a7c15);
        let pid = std::process::id() as u64;
        let stack = &nanos as *const u64 as u64;
        let mut seed = nanos ^ (pid << 32) ^ stack.rotate_left(17);
        if seed == 0 {
            seed = 0x9e3779b97f4a7c15;
        }
        Self(seed)
    }

    fn next_u64(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }
}

pub fn generate_safe_random_port(min_port: i32, max_port: i32, max_attempts: i32) -> i32 {
    if max_port < min_port || max_attempts <= 0 {
        return -1;
    }
    let span = (max_port as i64 - min_port as i64 + 1) as u64;
    let mut rng = SimpleRng::new();
    for _ in 0..max_attempts {
        let port = min_port as i64 + (rng.next_u64() % span) as i64;
        if !is_port_blacklisted(port as i32) {
            return port as i32;
        }
    }
    -1
}

/// Returns the configured port when it differs from `current`, else -1.
pub fn resolve_adb_port(current_port: i32, configured_port: i32, port_enabled: bool) -> i32 {
    if !port_enabled {
        return -1;
    }
    if (1..=65535).contains(&configured_port) && configured_port != current_port {
        configured_port
    } else {
        -1
    }
}

// ---------------------------------------------------------------------------
// Release metadata parsing
// ---------------------------------------------------------------------------

fn find_parenthesized_digits(s: &str, min_digits: usize) -> Option<i32> {
    let bytes = s.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'(' {
            let start = i + 1;
            let mut end = start;
            while end < bytes.len() && bytes[end].is_ascii_digit() {
                end += 1;
            }
            if end > start && end - start >= min_digits && end < bytes.len() && bytes[end] == b')' {
                if let Ok(value) = s[start..end].parse::<i32>() {
                    return Some(value);
                }
            }
        }
        i += 1;
    }
    None
}

pub fn parse_version_code(tag_name: &str) -> i32 {
    if let Some(value) = find_parenthesized_digits(tag_name, 1) {
        return value;
    }
    let version = tag_name.strip_prefix('v').unwrap_or(tag_name);
    let version = version.split('-').next().unwrap_or(version);
    let parts: Vec<&str> = version.split('.').collect();
    if parts.len() >= 2 {
        let Some(major) = parts[0].parse::<i32>().ok() else {
            return -1;
        };
        let Some(minor) = parts[1].parse::<i32>().ok() else {
            return -1;
        };
        let patch = parts.get(2).and_then(|p| p.parse::<i32>().ok()).unwrap_or(0);
        return major * 100000 + minor * 1000 + patch * 10;
    }
    -1
}

pub fn parse_version_code_from_body(body: &str) -> i32 {
    // (?i)versionCode\s*[=:：]?\s*(\d+)
    let lower = body.to_lowercase();
    let bytes = body.as_bytes();
    let lower_bytes = lower.as_bytes();
    let keyword = b"versioncode";
    let mut i = 0usize;
    while i + keyword.len() <= lower_bytes.len() {
        if &lower_bytes[i..i + keyword.len()] == keyword {
            let mut j = i + keyword.len();
            while j < bytes.len() && bytes[j].is_ascii_whitespace() {
                j += 1;
            }
            if j < bytes.len() && matches!(bytes[j], b'=' | b':' | 0xEF) {
                if bytes[j] == 0xEF {
                    // Full-width colon '：' is EF BC 9A in UTF-8.
                    if j + 2 < bytes.len() && bytes[j + 1] == 0xBC && bytes[j + 2] == 0x9A {
                        j += 3;
                    }
                } else {
                    j += 1;
                }
                while j < bytes.len() && bytes[j].is_ascii_whitespace() {
                    j += 1;
                }
            }
            let start = j;
            while j < bytes.len() && bytes[j].is_ascii_digit() {
                j += 1;
            }
            if j > start {
                if let Ok(value) = body[start..j].parse::<i32>() {
                    return value;
                }
            }
        }
        i += 1;
    }

    find_parenthesized_digits(body, 5).unwrap_or(-1)
}

pub fn parse_version_name(tag_name: &str) -> String {
    let name = tag_name.strip_prefix('v').unwrap_or(tag_name);
    let bytes = name.as_bytes();
    let mut out = String::with_capacity(name.len());
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'(' {
            let mut j = i + 1;
            while j < bytes.len() && bytes[j].is_ascii_digit() {
                j += 1;
            }
            if j > i + 1 && j < bytes.len() && bytes[j] == b')' {
                i = j + 1;
                continue;
            }
        }
        let ch = name[i..].chars().next().unwrap();
        out.push(ch);
        i += ch.len_utf8();
    }
    out
}

#[derive(Deserialize, Default)]
struct ReleaseJson {
    #[serde(default)]
    tag_name: String,
    #[serde(default)]
    body: String,
    #[serde(default)]
    assets: Option<Vec<AssetJson>>,
}

#[derive(Deserialize, Default)]
struct AssetJson {
    #[serde(default)]
    name: String,
    #[serde(default)]
    browser_download_url: String,
}

fn find_apk_download_url(assets: Option<&Vec<AssetJson>>) -> String {
    let Some(assets) = assets else {
        return String::new();
    };
    if assets.is_empty() {
        return String::new();
    }
    let mut fallback: Option<&str> = None;
    for asset in assets {
        let name = &asset.name;
        if !name.to_lowercase().ends_with(".apk") {
            continue;
        }
        let url = asset.browser_download_url.as_str();
        let lower = name.to_lowercase();
        if lower.contains("release") {
            return url.to_owned();
        }
        if fallback.is_none() && !lower.contains("debug") {
            fallback = Some(url);
        }
    }
    if let Some(url) = fallback {
        return url.to_owned();
    }
    for asset in assets {
        if asset.name.to_lowercase().ends_with(".apk") {
            return asset.browser_download_url.clone();
        }
    }
    String::new()
}

/// Returns `(versionName, versionCode, body, downloadUrl)` when valid.
pub fn parse_release_json(json: &str) -> Option<(String, i32, String, String)> {
    let parsed: ReleaseJson = serde_json::from_str(json).ok()?;
    let version_code = {
        let from_body = parse_version_code_from_body(&parsed.body);
        if from_body > 0 {
            from_body
        } else {
            parse_version_code(&parsed.tag_name)
        }
    };
    if version_code <= 0 {
        return None;
    }
    let version_name = parse_version_name(&parsed.tag_name);
    let url = find_apk_download_url(parsed.assets.as_ref());
    Some((version_name, version_code, parsed.body, url))
}

// ---------------------------------------------------------------------------
// Pinyin search
// ---------------------------------------------------------------------------

fn pinyin_initial(c: char) -> char {
    if !('\u{4e00}'..='\u{9fff}').contains(&c) {
        return c.to_lowercase().next().unwrap_or(c);
    }
    let mut buf = [0u8; 4];
    let text = c.encode_utf8(&mut buf);
    let (encoded, _, had_errors) = encoding_rs::GBK.encode(text);
    if had_errors || encoded.len() < 2 {
        return c;
    }
    let code = (encoded[0] as u32) * 256 + (encoded[1] as u32);
    match code {
        code if code < 0xB0A1 => c,
        code if code < 0xB0C5 => 'a',
        code if code < 0xB2C1 => 'b',
        code if code < 0xB4EE => 'c',
        code if code < 0xB6EA => 'd',
        code if code < 0xB7A2 => 'e',
        code if code < 0xB8C1 => 'f',
        code if code < 0xB9FE => 'g',
        code if code < 0xBBF7 => 'h',
        code if code < 0xBFA6 => 'j',
        code if code < 0xC0AC => 'k',
        code if code < 0xC2E8 => 'l',
        code if code < 0xC4C3 => 'm',
        code if code < 0xC5B6 => 'n',
        code if code < 0xC5BE => 'o',
        code if code < 0xC6DA => 'p',
        code if code < 0xC8BB => 'q',
        code if code < 0xC8F6 => 'r',
        code if code < 0xCBFA => 's',
        code if code < 0xCDDA => 't',
        code if code < 0xCEF4 => 'w',
        code if code < 0xD1B9 => 'x',
        code if code < 0xD4D1 => 'y',
        code if code < 0xD7FA => 'z',
        _ => c,
    }
}

pub fn pinyin_matches(text: &str, query: &str) -> bool {
    if query.is_empty() {
        return true;
    }
    let q = query.to_lowercase();
    if text.to_lowercase().contains(&q) {
        return true;
    }
    let initials: String = text
        .chars()
        .map(|c| {
            if ('\u{4e00}'..='\u{9fff}').contains(&c) {
                pinyin_initial(c)
            } else {
                c.to_lowercase().next().unwrap_or(c)
            }
        })
        .collect();
    initials.contains(&q)
}

// ---------------------------------------------------------------------------
// Environment helpers
// ---------------------------------------------------------------------------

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

fn get_adb_tcp_port() -> i32 {
    let first: i32 = android_prop("service.adb.tcp.port")
        .trim()
        .parse()
        .unwrap_or(-1);
    if first != -1 {
        return first;
    }
    android_prop("persist.adb.tcp.port")
        .trim()
        .parse()
        .unwrap_or(-1)
}

fn is_rooted() -> bool {
    let Some(path) = std::env::var_os("PATH") else {
        return false;
    };
    std::env::split_paths(&path).any(|dir| dir.join("su").exists())
}

#[cfg(any(target_os = "android", target_os = "linux"))]
fn get_wifi_ip_address() -> Option<String> {
    unsafe {
        let mut ifap: *mut libc::ifaddrs = ptr::null_mut();
        if libc::getifaddrs(&mut ifap) != 0 {
            return None;
        }
        let mut current = ifap;
        let mut result = None;
        while !current.is_null() {
            let ifa = &*current;
            if !ifa.ifa_name.is_null() {
                let name = CStr::from_ptr(ifa.ifa_name).to_string_lossy();
                let flags = ifa.ifa_flags;
                if name.starts_with("wlan")
                    && (flags & (libc::IFF_UP as u32)) != 0
                    && (flags & (libc::IFF_LOOPBACK as u32)) == 0
                    && !ifa.ifa_addr.is_null()
                    && (*ifa.ifa_addr).sa_family as i32 == libc::AF_INET
                {
                    let sin = ifa.ifa_addr as *const libc::sockaddr_in;
                    let addr = u32::from_be((*sin).sin_addr.s_addr);
                    if (addr >> 24) != 127 {
                        result = Some(std::net::Ipv4Addr::from(addr).to_string());
                        break;
                    }
                }
            }
            current = ifa.ifa_next;
        }
        libc::freeifaddrs(ifap);
        result
    }
}

#[cfg(not(any(target_os = "android", target_os = "linux")))]
fn get_wifi_ip_address() -> Option<String> {
    None
}


// ---------------------------------------------------------------------------
// ADB RSA public key encoding
// ---------------------------------------------------------------------------

const ANDROID_PUBKEY_MODULUS_SIZE_WORDS: usize = 64;

fn mod_inverse_u32(a: u32) -> Option<u32> {
    if a % 2 == 0 {
        return None;
    }
    let mut x: u32 = 1;
    for _ in 0..5 {
        x = x.wrapping_mul(2u32.wrapping_sub(a.wrapping_mul(x)));
    }
    if a.wrapping_mul(x) == 1 {
        Some(x)
    } else {
        None
    }
}

fn base64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity((input.len() + 2) / 3 * 4);
    for chunk in input.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = *chunk.get(1).unwrap_or(&0) as u32;
        let b2 = *chunk.get(2).unwrap_or(&0) as u32;
        let triple = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((triple >> 18) & 0x3f) as usize] as char);
        out.push(TABLE[((triple >> 12) & 0x3f) as usize] as char);
        if chunk.len() > 1 {
            out.push(TABLE[((triple >> 6) & 0x3f) as usize] as char);
        } else {
            out.push('=');
        }
        if chunk.len() > 2 {
            out.push(TABLE[(triple & 0x3f) as usize] as char);
        } else {
            out.push('=');
        }
    }
    out
}

fn bigint_words_le(value: &BigUint, count: usize) -> Vec<u32> {
    let mask = BigUint::from(0xffff_ffffu32);
    let mut tmp = value.clone();
    let mut out = Vec::with_capacity(count);
    for _ in 0..count {
        let word = (&tmp & &mask).to_u32().unwrap_or(0);
        out.push(word);
        tmp >>= 32;
    }
    out
}

/// Encodes an RSA public key in Android's `adb pubkey` format:
/// 524-byte little-endian struct (words, n0inv, n, rr, exponent), base64,
/// then `" <name>\0"`.
pub fn adb_encode_public_key(modulus_be: &[u8], exponent: i32, name: &str) -> Option<Vec<u8>> {
    let modulus = BigUint::from_bytes_be(modulus_be);
    let low = (&modulus & BigUint::from(0xffff_ffffu32)).to_u32()?;
    let inv = mod_inverse_u32(low)?;
    let n0inv = inv.wrapping_neg();

    let r = BigUint::from(1u32) << 2048;
    let rr = (&r * &r) % &modulus;

    let mut buffer = Vec::with_capacity(524);
    buffer.extend_from_slice(&(ANDROID_PUBKEY_MODULUS_SIZE_WORDS as u32).to_le_bytes());
    buffer.extend_from_slice(&n0inv.to_le_bytes());
    for word in bigint_words_le(&modulus, ANDROID_PUBKEY_MODULUS_SIZE_WORDS) {
        buffer.extend_from_slice(&word.to_le_bytes());
    }
    for word in bigint_words_le(&rr, ANDROID_PUBKEY_MODULUS_SIZE_WORDS) {
        buffer.extend_from_slice(&word.to_le_bytes());
    }
    buffer.extend_from_slice(&(exponent as u32).to_le_bytes());

    let mut out = base64_encode(&buffer).into_bytes();
    out.push(b' ');
    out.extend_from_slice(name.as_bytes());
    out.push(0);
    Some(out)
}

// ---------------------------------------------------------------------------
// Pairing packet headers
// ---------------------------------------------------------------------------

pub fn pairing_encode_header(version: i32, packet_type: i32, payload: i32) -> Vec<u8> {
    let mut out = Vec::with_capacity(6);
    out.push(version as u8);
    out.push(packet_type as u8);
    out.extend_from_slice(&payload.to_be_bytes());
    out
}

pub fn pairing_decode_header(header: &[u8]) -> Option<[i32; 3]> {
    if header.len() < 6 {
        return None;
    }
    Some([
        header[0] as i8 as i32,
        header[1] as i8 as i32,
        i32::from_be_bytes([header[2], header[3], header[4], header[5]]),
    ])
}

// ---------------------------------------------------------------------------
// JNI bridges
// ---------------------------------------------------------------------------

fn bytes_of(env: &JNIEnv, array: &JByteArray) -> Option<Vec<u8>> {
    if array.as_raw().is_null() {
        None
    } else {
        env.convert_byte_array(array).ok()
    }
}

fn new_byte_array(env: &JNIEnv, data: &[u8]) -> jbyteArray {
    match env.byte_array_from_slice(data) {
        Ok(array) => array.into_raw() as jbyteArray,
        Err(_) => ptr::null_mut(),
    }
}

fn new_int_array(env: &JNIEnv, values: &[i32]) -> jintArray {
    let Ok(array) = env.new_int_array(values.len() as i32) else {
        return ptr::null_mut();
    };
    if env.set_int_array_region(&array, 0, values).is_err() {
        return ptr::null_mut();
    }
    array.into_raw() as jintArray
}

fn jstring_to_string(env: &mut JNIEnv, value: &JString) -> Option<String> {
    if value.as_raw().is_null() {
        return None;
    }
    env.get_string(value).ok().map(|s| s.into())
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_adbEncodeMessage(
    env: JNIEnv,
    _class: JClass,
    command: jint,
    arg0: jint,
    arg1: jint,
    data: JByteArray,
) -> jbyteArray {
    let data = bytes_of(&env, &data).unwrap_or_default();
    let encoded = adb_encode_message(command, arg0, arg1, &data);
    new_byte_array(&env, &encoded)
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_adbDecodeHeader(
    env: JNIEnv,
    _class: JClass,
    header: JByteArray,
) -> jintArray {
    let bytes = bytes_of(&env, &header).unwrap_or_default();
    match adb_decode_header(&bytes) {
        Some(values) => new_int_array(&env, &values),
        None => new_int_array(&env, &[]),
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_adbValidateMessage(
    env: JNIEnv,
    _class: JClass,
    command: jint,
    data_length: jint,
    data_crc: jint,
    magic: jint,
    data: JByteArray,
) -> jboolean {
    let data = bytes_of(&env, &data).unwrap_or_default();
    if adb_validate_message(command, data_length, data_crc, magic, &data) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_adbChecksum(
    env: JNIEnv,
    _class: JClass,
    data: JByteArray,
) -> jint {
    let data = bytes_of(&env, &data).unwrap_or_default();
    adb_checksum(&data)
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_isPortReachable(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    timeout_ms: jint,
) -> jboolean {
    let Some(host) = jstring_to_string(&mut env, &host) else {
        return JNI_FALSE;
    };
    if is_port_reachable(&host, port, timeout_ms) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_waitForPort(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    timeout_ms: jint,
    interval_ms: jint,
) -> jboolean {
    let Some(host) = jstring_to_string(&mut env, &host) else {
        return JNI_FALSE;
    };
    if wait_for_port(&host, port, timeout_ms, interval_ms) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_resolveAdbPort(
    _env: JNIEnv,
    _class: JClass,
    current_port: jint,
    configured_port: jint,
    port_enabled: jboolean,
) -> jint {
    resolve_adb_port(current_port, configured_port, port_enabled != 0)
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_isPortBlacklisted(
    _env: JNIEnv,
    _class: JClass,
    port: jint,
) -> jboolean {
    if is_port_blacklisted(port) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_generateSafeRandomPort(
    _env: JNIEnv,
    _class: JClass,
    min_port: jint,
    max_port: jint,
    max_attempts: jint,
) -> jint {
    generate_safe_random_port(min_port, max_port, max_attempts)
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_parseReleaseJson(
    mut env: JNIEnv,
    _class: JClass,
    json: JString,
) -> jobjectArray {
    let Some(json) = jstring_to_string(&mut env, &json) else {
        return ptr::null_mut();
    };
    let Some((version_name, version_code, body, url)) = parse_release_json(&json) else {
        return ptr::null_mut();
    };
    let Ok(array) = env.new_object_array(4, "java/lang/String", JObject::null()) else {
        return ptr::null_mut();
    };
    let values = [version_name, version_code.to_string(), body, url];
    for (i, value) in values.iter().enumerate() {
        let Ok(jvalue) = env.new_string(value) else {
            return ptr::null_mut();
        };
        if env
            .set_object_array_element(&array, i as i32, &jvalue)
            .is_err()
        {
            return ptr::null_mut();
        }
    }
    array.into_raw() as jobjectArray
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_pinyinMatches(
    mut env: JNIEnv,
    _class: JClass,
    text: JString,
    query: JString,
) -> jboolean {
    let (Some(text), Some(query)) = (
        jstring_to_string(&mut env, &text),
        jstring_to_string(&mut env, &query),
    ) else {
        return JNI_FALSE;
    };
    if pinyin_matches(&text, &query) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_getWifiIpAddress(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    match get_wifi_ip_address() {
        Some(ip) => match env.new_string(ip) {
            Ok(value) => value.into_raw() as jstring,
            Err(_) => ptr::null_mut(),
        },
        None => ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_isRooted(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if is_rooted() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_getAdbTcpPort(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    get_adb_tcp_port()
}


#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_adbEncodePublicKey(
    mut env: JNIEnv,
    _class: JClass,
    modulus: JByteArray,
    exponent: jint,
    name: JString,
) -> jbyteArray {
    let modulus = bytes_of(&env, &modulus).unwrap_or_default();
    let Some(name) = jstring_to_string(&mut env, &name) else {
        return ptr::null_mut();
    };
    match adb_encode_public_key(&modulus, exponent, &name) {
        Some(encoded) => new_byte_array(&env, &encoded),
        None => ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_pairingEncodeHeader(
    env: JNIEnv,
    _class: JClass,
    version: jint,
    packet_type: jint,
    payload: jint,
) -> jbyteArray {
    let encoded = pairing_encode_header(version, packet_type, payload);
    new_byte_array(&env, &encoded)
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_manager_nativecore_StellarNative_pairingDecodeHeader(
    env: JNIEnv,
    _class: JClass,
    header: JByteArray,
) -> jintArray {
    let bytes = bytes_of(&env, &header).unwrap_or_default();
    match pairing_decode_header(&bytes) {
        Some(values) => new_int_array(&env, &values),
        None => new_int_array(&env, &[]),
    }
}

// Keep `JObjectArray` referenced for older jni type imports.
#[allow(dead_code)]
fn _unused(_: JObjectArray, _: c_int) {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn adb_message_roundtrip() {
        let encoded = adb_encode_message(0x4e584e43, 0x01000000, 4096, b"host::\0");
        let header = adb_decode_header(&encoded).unwrap();
        assert_eq!(header[0], 0x4e584e43);
        assert_eq!(header[1], 0x01000000);
        assert_eq!(header[2], 4096);
        assert_eq!(header[3], 7);
        assert_eq!(header[4], adb_checksum(b"host::\0"));
        assert_eq!(header[5], !0x4e584e43);
        assert!(adb_validate_message(
            header[0],
            header[3],
            header[4],
            header[5],
            &encoded[24..]
        ));
        assert!(!adb_validate_message(header[0], 7, header[4] + 1, header[5], &encoded[24..]));
    }

    #[test]
    fn version_parsing_matches_kotlin() {
        assert_eq!(parse_version_code("v1.4"), 104000);
        assert_eq!(parse_version_code("v1.2.1"), 102010);
        assert_eq!(parse_version_code("v1.0.18(100180)"), 100180);
        assert_eq!(parse_version_code("bad"), -1);
        assert_eq!(parse_version_name("v1.4"), "1.4");
        assert_eq!(parse_version_name("v1.0.18(100180)"), "1.0.18");
        assert_eq!(parse_version_code_from_body("versionCode 105000"), 105000);
        assert_eq!(parse_version_code_from_body("版本 (105000)"), 105000);
        assert_eq!(parse_version_code_from_body("versionCode: 106000"), 106000);
        assert_eq!(parse_version_code_from_body("nothing"), -1);
    }

    #[test]
    fn release_json_parsing() {
        let json = r#"{
            "tag_name": "v1.5",
            "body": "versionCode 105000\nnotes",
            "assets": [
                {"name": "Stellar-v1.5-debug-arm64.apk", "browser_download_url": "https://example/debug.apk"},
                {"name": "Stellar-v1.5-arm64-release.apk", "browser_download_url": "https://example/release.apk"},
                {"name": "SHA256SUMS.txt", "browser_download_url": "https://example/sums"}
            ]
        }"#;
        let parsed = parse_release_json(json).unwrap();
        assert_eq!(parsed.0, "1.5");
        assert_eq!(parsed.1, 105000);
        assert_eq!(parsed.3, "https://example/release.apk");
    }

    #[test]
    fn port_helpers() {
        assert!(is_port_blacklisted(5555));
        assert!(!is_port_blacklisted(1988));
        let port = generate_safe_random_port(1000, 9999, 100);
        assert!((1000..=9999).contains(&port));
        assert!(!is_port_blacklisted(port));
        assert_eq!(resolve_adb_port(5555, 1988, true), 1988);
        assert_eq!(resolve_adb_port(1988, 1988, true), -1);
        assert_eq!(resolve_adb_port(5555, 1988, false), -1);
        assert_eq!(resolve_adb_port(5555, 0, true), -1);
    }

    #[test]
    fn pinyin_matching() {
        assert!(pinyin_matches("微信", "wx"));
        assert!(pinyin_matches("微信", "微信"));
        assert!(pinyin_matches("WeChat", "we"));
        assert!(!pinyin_matches("微信", "qq"));
        assert!(pinyin_matches("any", ""));
    }


    #[test]
    fn adb_public_key_encoding_matches_reference() {
        let modulus: Vec<u8> = vec![0xc3; 256];
        let encoded = adb_encode_public_key(&modulus, 65537, "stellar").unwrap();
        let text = String::from_utf8_lossy(&encoded);
        assert!(text.starts_with("QAAAABU7sRPDw8PDw8PDw8PDw8PDw8PDw8P"));
        assert!(text.ends_with("EAAQA= stellar\0"));
    }

    #[test]
    fn pairing_header_roundtrip() {
        let encoded = pairing_encode_header(1, 0, 32);
        assert_eq!(encoded, vec![1, 0, 0, 0, 0, 32]);
        let decoded = pairing_decode_header(&encoded).unwrap();
        assert_eq!(decoded, [1, 0, 32]);
    }
}
