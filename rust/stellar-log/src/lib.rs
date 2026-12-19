//! Rust log core for Stellar.
//!
//! The Android server process (`stellar_server`) records its logs through this
//! library via JNI. The Kotlin side only forwards records and persists the
//! lines that this engine marks as reportable.
//!
//! Responsibilities kept in Rust:
//! - level handling and text formatting (same wire format as before)
//! - bounded ring buffer
//! - retention time (hours, 0 = keep forever)
//! - minimum report level used to decide which records are persisted

use jni::objects::{JClass, JObject, JString};
use jni::sys::{jint, jlong, jobjectArray, jstring};
use jni::JNIEnv;
use std::collections::VecDeque;
use std::sync::{Mutex, OnceLock};

const DEFAULT_MAX_ENTRIES: usize = 500;
const DEFAULT_REPORT_LEVEL: i32 = 6; // android.util.Log.ERROR
const DEFAULT_RETENTION_HOURS: i64 = 168; // 7 days
const HOUR_MILLIS: i64 = 3_600_000;

#[derive(Clone, Debug)]
struct LogRecord {
    timestamp_ms: i64,
    level: i32,
    tag: String,
    message: String,
}

struct LogState {
    entries: VecDeque<LogRecord>,
    retention_hours: i64,
    report_level: i32,
    max_entries: usize,
}

impl Default for LogState {
    fn default() -> Self {
        Self {
            entries: VecDeque::new(),
            retention_hours: DEFAULT_RETENTION_HOURS,
            report_level: DEFAULT_REPORT_LEVEL,
            max_entries: DEFAULT_MAX_ENTRIES,
        }
    }
}

impl LogState {
    fn prune(&mut self, now_ms: i64) {
        if self.retention_hours > 0 {
            let max_age = self.retention_hours.saturating_mul(HOUR_MILLIS);
            let cutoff = now_ms.saturating_sub(max_age);
            self.entries.retain(|record| record.timestamp_ms >= cutoff);
        }
        while self.entries.len() > self.max_entries {
            self.entries.pop_front();
        }
    }

    fn add(&mut self, level: i32, tag: &str, message: &str, now_ms: i64) -> Option<String> {
        if !(2..=7).contains(&level) {
            return None;
        }
        let record = LogRecord {
            timestamp_ms: now_ms,
            level,
            tag: tag.to_owned(),
            message: message.to_owned(),
        };
        let reportable = level >= self.report_level;
        self.entries.push_back(record);
        self.prune(now_ms);
        if reportable {
            self.entries.back().map(format_record)
        } else {
            None
        }
    }

    fn logs(&mut self, now_ms: i64) -> Vec<String> {
        self.prune(now_ms);
        self.entries.iter().map(format_record).collect()
    }

    fn logs_since(&mut self, since_ms: i64, now_ms: i64) -> Vec<String> {
        self.prune(now_ms);
        self.entries
            .iter()
            .filter(|record| record.timestamp_ms >= since_ms)
            .map(format_record)
            .collect()
    }

    fn configure(&mut self, retention_hours: i64, report_level: i32, max_entries: usize, now_ms: i64) {
        self.retention_hours = retention_hours.max(0);
        if (2..=7).contains(&report_level) {
            self.report_level = report_level;
        }
        if max_entries > 0 {
            self.max_entries = max_entries;
        }
        self.prune(now_ms);
    }
}

fn engine() -> &'static Mutex<LogState> {
    static ENGINE: OnceLock<Mutex<LogState>> = OnceLock::new();
    ENGINE.get_or_init(|| Mutex::new(LogState::default()))
}

fn level_name(level: i32) -> char {
    match level {
        2 => 'V',
        3 => 'D',
        4 => 'I',
        5 => 'W',
        6 => 'E',
        7 => 'A',
        _ => '?',
    }
}

fn format_timestamp(timestamp_ms: i64) -> String {
    let seconds = timestamp_ms.div_euclid(1000) as libc::time_t;
    let millis = timestamp_ms.rem_euclid(1000);
    let mut tm: libc::tm = unsafe { std::mem::zeroed() };
    let result = unsafe { libc::localtime_r(&seconds, &mut tm) };
    if result.is_null() {
        return format!("01-01 00:00:00.{:03}", millis);
    }
    format!(
        "{:02}-{:02} {:02}:{:02}:{:02}.{:03}",
        tm.tm_mon + 1,
        tm.tm_mday,
        tm.tm_hour,
        tm.tm_min,
        tm.tm_sec,
        millis
    )
}

fn format_record(record: &LogRecord) -> String {
    format!(
        "{} {}/{}: {}",
        format_timestamp(record.timestamp_ms),
        level_name(record.level),
        record.tag,
        record.message
    )
}

fn lock_state() -> std::sync::MutexGuard<'static, LogState> {
    engine().lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

fn read_jstring(env: &mut JNIEnv, value: JString) -> String {
    if value.as_raw().is_null() {
        return String::new();
    }
    env.get_string(&value)
        .map(|value| value.into())
        .unwrap_or_default()
}

fn empty_string_array() -> jobjectArray {
    std::ptr::null_mut()
}

fn to_string_array(env: &mut JNIEnv, values: Vec<String>) -> jobjectArray {
    let class = match env.find_class("java/lang/String") {
        Ok(class) => class,
        Err(_) => return empty_string_array(),
    };
    let array = match env.new_object_array(values.len() as jint, class, JObject::null()) {
        Ok(array) => array,
        Err(_) => return empty_string_array(),
    };
    for (index, value) in values.into_iter().enumerate() {
        if let Ok(value) = env.new_string(value) {
            let _ = env.set_object_array_element(&array, index as jint, value);
        }
    }
    array.into_raw()
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_server_util_NativeLog_add(
    mut env: JNIEnv,
    _class: JClass,
    level: jint,
    tag: JString,
    message: JString,
    now_ms: jlong,
) -> jstring {
    let tag = read_jstring(&mut env, tag);
    let message = read_jstring(&mut env, message);
    let line = {
        let mut state = lock_state();
        state.add(level, &tag, &message, now_ms)
    };
    match line {
        Some(line) => match env.new_string(line) {
            Ok(value) => value.into_raw(),
            Err(_) => std::ptr::null_mut(),
        },
        None => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_server_util_NativeLog_configure(
    _env: JNIEnv,
    _class: JClass,
    retention_hours: jint,
    report_level: jint,
    max_entries: jint,
) {
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|duration| duration.as_millis() as i64)
        .unwrap_or(0);
    let mut state = lock_state();
    state.configure(
        retention_hours as i64,
        report_level,
        if max_entries > 0 { max_entries as usize } else { DEFAULT_MAX_ENTRIES },
        now,
    );
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_server_util_NativeLog_getLogs(
    mut env: JNIEnv,
    _class: JClass,
) -> jobjectArray {
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|duration| duration.as_millis() as i64)
        .unwrap_or(0);
    let lines = { lock_state().logs(now) };
    to_string_array(&mut env, lines)
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_server_util_NativeLog_getLogsSince(
    mut env: JNIEnv,
    _class: JClass,
    since_ms: jlong,
) -> jobjectArray {
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|duration| duration.as_millis() as i64)
        .unwrap_or(0);
    let lines = { lock_state().logs_since(since_ms, now) };
    to_string_array(&mut env, lines)
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_server_util_NativeLog_clear(
    _env: JNIEnv,
    _class: JClass,
) {
    lock_state().entries.clear();
}

#[no_mangle]
pub extern "system" fn Java_roro_stellar_server_util_NativeLog_prune(
    _env: JNIEnv,
    _class: JClass,
    now_ms: jlong,
) {
    lock_state().prune(now_ms);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn add_formats_line_and_filters_by_report_level() {
        let mut state = LogState::default();
        state.configure(24, 5, 10, 0);
        let error_line = state.add(6, "Tag", "boom", 1_700_000_000_123).expect("error must be persisted");
        assert!(error_line.ends_with(" E/Tag: boom"));
        assert!(error_line.contains(".123"));
        let info_line = state.add(4, "Tag", "hello", 1_700_000_000_456);
        assert!(info_line.is_none());
        assert_eq!(state.logs(1_700_000_000_500).len(), 2);
    }

    #[test]
    fn retention_drops_old_entries_and_zero_keeps_forever() {
        let mut state = LogState::default();
        state.configure(1, 2, 100, 0);
        state.add(4, "T", "old", 0);
        state.add(4, "T", "new", 3_600_001);
        let lines = state.logs(3_600_002);
        assert_eq!(lines.len(), 1);
        assert!(lines[0].ends_with(" I/T: new"));

        state.configure(0, 2, 100, 0);
        state.add(4, "T", "older", 0);
        assert_eq!(state.logs(10_000_000_000).len(), 2);
    }

    #[test]
    fn buffer_is_bounded_and_since_filters() {
        let mut state = LogState::default();
        state.configure(0, 2, 3, 0);
        for index in 0..5 {
            state.add(4, "T", &format!("m{index}"), index as i64);
        }
        let all = state.logs(10);
        assert_eq!(all.len(), 3);
        assert!(all[0].ends_with(" I/T: m2"));
        let since = state.logs_since(3, 10);
        assert_eq!(since.len(), 2);
        assert!(since[0].ends_with(" I/T: m3"));
    }

    #[test]
    fn configure_clamps_invalid_values() {
        let mut state = LogState::default();
        state.configure(-5, 99, 0, 0);
        assert_eq!(state.retention_hours, 0);
        assert_eq!(state.report_level, DEFAULT_REPORT_LEVEL);
        assert_eq!(state.max_entries, DEFAULT_MAX_ENTRIES);
    }
}
