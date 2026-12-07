//! 隐私 PIN 的加盐哈希（替代 `ui_prefs.json` 里的明文）。
//!
//! 与备份同族的 PBKDF2-HMAC-SHA256，120_000 轮；落盘只存 `salt(hex)` + `hash(hex)`，
//! 明文 PIN 永不写入磁盘。旧版本留下的 `privacyPin` 字段在 [`crate::`]UI 层首次读取时迁移。

use pbkdf2::pbkdf2_hmac;
use sha2::Sha256;

/// 盐长度（字节）。
pub const SALT_LEN: usize = 16;
/// KDF 轮数（与加密备份一致，便于口径统一）。
pub const ITERATIONS: u32 = 120_000;
/// 输出长度（字节）。
pub const HASH_LEN: usize = 32;
/// PIN 最短位数。
pub const MIN_LEN: usize = 4;
/// PIN 最长位数。
pub const MAX_LEN: usize = 12;

/// 校验 PIN 形态：4–12 位 ASCII 数字。
pub fn is_valid_pin(pin: &str) -> bool {
    let len = pin.chars().count();
    (MIN_LEN..=MAX_LEN).contains(&len) && pin.chars().all(|c| c.is_ascii_digit())
}

/// 新随机盐（hex）。
pub fn new_salt_hex() -> String {
    let mut bytes = [0u8; SALT_LEN];
    if getrandom::getrandom(&mut bytes).is_err() {
        // 极端情况下（无熵）退化为时间派生，仍然不落明文。
        let seed = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos() as u64)
            .unwrap_or(0);
        for (i, b) in bytes.iter_mut().enumerate() {
            *b = (seed.rotate_left(i as u32 * 7) >> 8) as u8;
        }
    }
    to_hex(&bytes)
}

/// `PIN + salt(hex)` → hash(hex)；salt 非法返回 `None`。
pub fn hash_pin(pin: &str, salt_hex: &str) -> Option<String> {
    let salt = from_hex(salt_hex)?;
    if salt.len() != SALT_LEN {
        return None;
    }
    let mut out = [0u8; HASH_LEN];
    pbkdf2_hmac::<Sha256>(pin.as_bytes(), &salt, ITERATIONS, &mut out);
    Some(to_hex(&out))
}

/// 常数时间校验 PIN。
pub fn verify_pin(pin: &str, salt_hex: &str, expected_hex: &str) -> bool {
    let expected = expected_hex.trim().to_ascii_lowercase();
    if expected.is_empty() {
        return false;
    }
    match hash_pin(pin, salt_hex) {
        Some(actual) => constant_time_eq(actual.as_bytes(), expected.as_bytes()),
        None => false,
    }
}

pub(crate) fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

pub(crate) fn to_hex(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

pub(crate) fn from_hex(text: &str) -> Option<Vec<u8>> {
    let text = text.trim();
    if text.len() % 2 != 0 {
        return None;
    }
    let mut out = Vec::with_capacity(text.len() / 2);
    let bytes = text.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        let hi = (bytes[i] as char).to_digit(16)? as u8;
        let lo = (bytes[i + 1] as char).to_digit(16)? as u8;
        out.push((hi << 4) | lo);
        i += 2;
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_pin_shape() {
        assert!(is_valid_pin("1234"));
        assert!(is_valid_pin("123456789012"));
        assert!(!is_valid_pin("123"));
        assert!(!is_valid_pin("1234567890123"));
        assert!(!is_valid_pin("12a4"));
        assert!(!is_valid_pin(""));
    }

    #[test]
    fn hash_and_verify_roundtrip() {
        let salt = new_salt_hex();
        let hash = hash_pin("2468", &salt).expect("hash");
        assert_eq!(hash.len(), HASH_LEN * 2);
        assert!(verify_pin("2468", &salt, &hash));
        assert!(!verify_pin("2469", &salt, &hash));
        assert!(!verify_pin("2468", &salt, ""));
    }

    #[test]
    fn different_salts_give_different_hashes() {
        let a = hash_pin("1234", &new_salt_hex()).expect("a");
        let b = hash_pin("1234", &new_salt_hex()).expect("b");
        assert_ne!(a, b);
    }

    #[test]
    fn rejects_bad_salt() {
        assert!(hash_pin("1234", "zz").is_none());
        assert!(hash_pin("1234", "").is_none());
        assert!(hash_pin("1234", &new_salt_hex()[..8]).is_none());
    }
}
