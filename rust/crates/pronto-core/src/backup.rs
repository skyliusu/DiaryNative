//! 加密备份：与 Kotlin `BackupManager.encrypt/decrypt` **字节兼容**。
//!
//! 布局：`MAGIC("SGB1") || salt(16) || iv(12) || AES-256-GCM(ct)`
//! KDF：PBKDF2-HMAC-SHA256，120_000 轮，256-bit key（对齐 `PBEKeySpec`）。

use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Key};
use pbkdf2::pbkdf2_hmac;
use sha2::Sha256;

pub const MAGIC: &[u8; 4] = b"SGB1";
const SALT_LEN: usize = 16;
const IV_LEN: usize = 12;
const ITERATIONS: u32 = 120_000;

#[derive(Debug, PartialEq, Eq)]
pub enum BackupError {
    BadMagic,
    TooShort,
    WrongPassword,
    Crypto,
    /// 读文件失败（不存在 / 无权限）。
    Io(String),
}

impl std::fmt::Display for BackupError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            BackupError::BadMagic => write!(f, "不是拾光加密备份（magic 不符）"),
            BackupError::TooShort => write!(f, "备份文件过短"),
            BackupError::WrongPassword => write!(f, "密码错误或数据损坏"),
            BackupError::Crypto => write!(f, "加解密失败"),
            BackupError::Io(e) => write!(f, "读取备份文件失败：{e}"),
        }
    }
}
impl std::error::Error for BackupError {}

fn derive_key(password: &str, salt: &[u8]) -> [u8; 32] {
    let mut key = [0u8; 32];
    pbkdf2_hmac::<Sha256>(password.as_bytes(), salt, ITERATIONS, &mut key);
    key
}

fn get_random(buf: &mut [u8]) -> Result<(), BackupError> {
    getrandom::getrandom(buf).map_err(|_| BackupError::Crypto)
}

/// 生成随机口令（`bytes` 字节 → 2*`bytes` 位 hex）。
///
/// 用途：自动备份的「本机密钥」——不需要用户记，也不会随备份文件离开设备。
pub fn random_password(bytes: usize) -> String {
    let mut buf = vec![0u8; bytes.max(8)];
    if getrandom::getrandom(&mut buf).is_err() {
        return crate::pin::new_salt_hex();
    }
    crate::pin::to_hex(&buf)
}

/// 加密 UTF-8 JSON → `SGB1||salt||iv||ct`。
pub fn encrypt(json: &str, password: &str) -> Result<Vec<u8>, BackupError> {
    let mut salt = [0u8; SALT_LEN];
    let mut iv = [0u8; IV_LEN];
    get_random(&mut salt)?;
    get_random(&mut iv)?;

    let key = derive_key(password, &salt);
    let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(&key));
    let ct = cipher
        .encrypt(
            aes_gcm::Nonce::from_slice(&iv),
            Payload { msg: json.as_bytes(), aad: b"" },
        )
        .map_err(|_| BackupError::Crypto)?;

    let mut out = Vec::with_capacity(4 + SALT_LEN + IV_LEN + ct.len());
    out.extend_from_slice(MAGIC);
    out.extend_from_slice(&salt);
    out.extend_from_slice(&iv);
    out.extend_from_slice(&ct);
    Ok(out)
}

/// 解密：先按 Kotlin 当前格式（无 AAD）验证，再兼容旧版将 magic 作为 AAD 的备份。
/// 密码错误映射为 [`BackupError::WrongPassword`]（GCM 校验失败）。
pub fn decrypt(bytes: &[u8], password: &str) -> Result<String, BackupError> {
    let magic_len = MAGIC.len();
    if bytes.len() < magic_len + SALT_LEN + IV_LEN + 16 {
        return Err(BackupError::TooShort);
    }
    if &bytes[..magic_len] != MAGIC {
        return Err(BackupError::BadMagic);
    }
    let salt = &bytes[magic_len..magic_len + SALT_LEN];
    let iv = &bytes[magic_len + SALT_LEN..magic_len + SALT_LEN + IV_LEN];
    let body = &bytes[magic_len + SALT_LEN + IV_LEN..];

    let key = derive_key(password, salt);
    let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(&key));
    let nonce = aes_gcm::Nonce::from_slice(iv);
    let pt = cipher
        .decrypt(nonce, Payload { msg: body, aad: b"" })
        .or_else(|_| cipher.decrypt(nonce, Payload { msg: body, aad: MAGIC }))
        .map_err(|_| BackupError::WrongPassword)?;
    String::from_utf8(pt).map_err(|_| BackupError::Crypto)
}

/// 读取本地 `.sgbk` 文件并解密成 JSON 文本。
pub fn decrypt_file(path: &std::path::Path, password: &str) -> Result<String, BackupError> {
    let bytes = std::fs::read(path).map_err(|e| BackupError::Io(e.to_string()))?;
    decrypt(&bytes, password)
}

#[cfg(test)]
mod tests {
    use super::*;

    // Generated independently with Node.js crypto.pbkdf2Sync(..., "sha256")
    // and crypto.createCipheriv("aes-256-gcm", ...), without any AAD.
    const NO_AAD_KNOWN_ANSWER: &str = concat!(
        "53474231",
        "000102030405060708090a0b0c0d0e0f",
        "101112131415161718191a1b",
        "081f68c3a93eae504e974a57c65bac12",
        "628fef1372414d09dfa313a718c66a984",
        "031ae85cc16915df722412e88ebd0087",
        "87999a712b157b7",
    );

    // Same independently derived inputs, with the legacy AAD "SGB1".
    const LEGACY_AAD_KNOWN_ANSWER: &str = concat!(
        "53474231",
        "000102030405060708090a0b0c0d0e0f",
        "101112131415161718191a1b",
        "081f68c3a93eae504e974a57c65bac12",
        "628fef1372414d09dfa313a718c66a984",
        "031ae85cc16915d07f9c48a6f53f076e",
        "e18f72d5dc4f4af",
    );

    fn decode_hex(hex: &str) -> Vec<u8> {
        hex.as_bytes()
            .chunks_exact(2)
            .map(|pair| u8::from_str_radix(std::str::from_utf8(pair).unwrap(), 16).unwrap())
            .collect()
    }

    #[test]
    fn no_aad_known_answer() {
        let blob = decode_hex(NO_AAD_KNOWN_ANSWER);
        let json = r#"{"memories":[{"id":1,"title":"你好"}]}"#;
        assert_eq!(decrypt(&blob, "password123").expect("decrypt"), json);
    }

    #[test]
    fn legacy_aad_known_answer() {
        let blob = decode_hex(LEGACY_AAD_KNOWN_ANSWER);
        let json = r#"{"memories":[{"id":1,"title":"你好"}]}"#;
        assert_eq!(decrypt(&blob, "password123").expect("decrypt legacy"), json);
    }

    #[test]
    fn encrypt_uses_no_aad() {
        let blob = encrypt("secret", "password123").expect("encrypt");
        let salt_start = MAGIC.len();
        let iv_start = salt_start + SALT_LEN;
        let body_start = iv_start + IV_LEN;
        let key = derive_key("password123", &blob[salt_start..iv_start]);
        let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(&key));
        let plaintext = cipher
            .decrypt(
                aes_gcm::Nonce::from_slice(&blob[iv_start..body_start]),
                Payload { msg: &blob[body_start..], aad: b"" },
            )
            .expect("encrypt must use empty AAD");
        assert_eq!(plaintext, b"secret".to_vec());
    }

    #[test]
    fn roundtrip() {
        let json = r#"{"memories":[{"id":1,"title":"你好"}]}"#;
        let blob = encrypt(json, "password123").expect("encrypt");
        assert_eq!(&blob[..4], MAGIC);
        assert!(blob.len() > 4 + 16 + 12 + 16);
        let back = decrypt(&blob, "password123").expect("decrypt");
        assert_eq!(back, json);
    }

    #[test]
    fn wrong_password_fails() {
        let blob = encrypt("secret", "correct").unwrap();
        assert_eq!(decrypt(&blob, "wrong"), Err(BackupError::WrongPassword));
    }

    #[test]
    fn bad_magic() {
        let mut blob = vec![0u8; 64];
        blob[..4].copy_from_slice(b"XXXX");
        assert_eq!(decrypt(&blob, "x"), Err(BackupError::BadMagic));
    }

    #[test]
    fn decrypt_file_roundtrip_and_missing() {
        let dir = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/test-tmp/backup-file");
        std::fs::create_dir_all(&dir).expect("mkdir");
        let path = dir.join("backup-encrypted.sgbk");
        let json = r#"{"memories":[{"id":7}],"groups":[]}"#;
        std::fs::write(&path, encrypt(json, "password123").unwrap()).expect("write");

        assert_eq!(decrypt_file(&path, "password123").expect("decrypt"), json);
        assert_eq!(decrypt_file(&path, "wrongpass"), Err(BackupError::WrongPassword));

        let missing = dir.join("nope.sgbk");
        match decrypt_file(&missing, "x") {
            Err(BackupError::Io(_)) => {}
            other => panic!("缺失文件应返回 Io，实际 {other:?}"),
        }
    }
}
