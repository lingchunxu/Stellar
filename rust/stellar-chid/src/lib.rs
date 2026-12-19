//! UID/GID parsing for the `chid` privilege-dropping helper.
//!
//! Mirrors the old `chid.cpp` argument format: `uidgids` is a comma separated
//! list where the first token sets uid+gid, the second sets gid and the rest
//! are supplementary groups. Tokens may be user/group names or numbers.

use std::ffi::CString;

/// Maximum number of supplementary groups accepted by chid.
pub const MAX_GROUPS: usize = 10;

/// C `atoi`-like numeric conversion (leading integer, 0 when absent).
pub fn atoi(s: &str) -> u32 {
    let s = s.trim_start();
    let mut chars = s.chars().peekable();
    let mut neg = false;
    if let Some(&c) = chars.peek() {
        if c == '-' {
            neg = true;
            chars.next();
        } else if c == '+' {
            chars.next();
        }
    }
    let mut value: i64 = 0;
    for c in chars {
        let Some(d) = c.to_digit(10) else {
            break;
        };
        value = value.saturating_mul(10).saturating_add(d as i64);
    }
    if neg {
        value = -value;
    }
    value as u32
}

fn lookup_uid_gid(token: &str) -> Option<(u32, u32)> {
    let c = CString::new(token).ok()?;
    unsafe {
        let pw = libc::getpwnam(c.as_ptr());
        if pw.is_null() {
            None
        } else {
            Some(((*pw).pw_uid, (*pw).pw_gid))
        }
    }
}

/// Resolves a token to a uid/gid pair the way `pwtoid` did.
pub fn pwtoid(token: &str) -> (u32, u32) {
    lookup_uid_gid(token).unwrap_or_else(|| {
        let id = atoi(token);
        (id, id)
    })
}

/// Resolves a token to a gid only (for the gid / supplementary group fields).
pub fn pwtogid(token: &str) -> u32 {
    lookup_uid_gid(token).map(|(_, gid)| gid).unwrap_or_else(|| atoi(token))
}

/// Parses the `uidgids` argument.
pub fn parse_uidgids(spec: &str) -> (u32, u32, Vec<u32>) {
    if spec.is_empty() {
        return (0, 0, Vec::new());
    }
    let mut tokens = spec.split(',');
    let first = tokens.next().unwrap_or("");
    let (uid, mut gid) = pwtoid(first);

    let Some(second) = tokens.next() else {
        return (uid, gid, Vec::new());
    };
    gid = pwtogid(second);

    let mut groups = Vec::new();
    for token in tokens {
        if groups.len() >= MAX_GROUPS {
            eprintln!("chid: 组 ID 数量过多");
            break;
        }
        groups.push(pwtogid(token));
    }
    (uid, gid, groups)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_single_uid() {
        let (uid, gid, groups) = parse_uidgids("2000");
        assert_eq!((uid, gid), (2000, 2000));
        assert!(groups.is_empty());
    }

    #[test]
    fn parses_uid_and_gid() {
        let (uid, gid, groups) = parse_uidgids("2000,1000");
        assert_eq!((uid, gid), (2000, 1000));
        assert!(groups.is_empty());
    }

    #[test]
    fn parses_supplementary_groups() {
        let (uid, gid, groups) = parse_uidgids("2000,1000,1015,3003");
        assert_eq!((uid, gid), (2000, 1000));
        assert_eq!(groups, vec![1015, 3003]);
    }

    #[test]
    fn empty_spec_is_root() {
        assert_eq!(parse_uidgids(""), (0, 0, Vec::new()));
    }

    #[test]
    fn caps_supplementary_groups() {
        let spec = format!("2000,1000,{}", (1..=20).map(|i| i.to_string()).collect::<Vec<_>>().join(","));
        let (_, _, groups) = parse_uidgids(&spec);
        assert_eq!(groups.len(), MAX_GROUPS);
    }

    #[test]
    fn atoi_matches_c_semantics() {
        assert_eq!(atoi("123abc"), 123);
        assert_eq!(atoi(" 42"), 42);
        assert_eq!(atoi("abc"), 0);
        assert_eq!(atoi("-1"), u32::MAX);
    }
}
