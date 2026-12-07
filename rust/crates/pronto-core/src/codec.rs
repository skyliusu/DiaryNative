//! JSON 列编解码：严格对齐 Kotlin `Converters`（`app/src/main/java/com/mt/pronto/data/db/Entities.kt`）。
//!
//! 这一层是数据兼容的高危区：Room 把 `List<String>` / `List<SnapElement>` 存成 TEXT 列，
//! Rust 侧一旦解析口径不同（空白元素、非字符串、null、损坏数据），列表就会莫名少项或多出空串。
//! 所以这里 1:1 复刻 Kotlin 的容错行为，并用单元测试锁住：
//! - 空值 / 空串 / 全是空白 → 空列表；
//! - 解析失败 → 空列表（不 panic，不返回 Err）；
//! - 逐项 `optString` 后跳过空白项。

use crate::model::SnapElement;
use serde_json::Value;

/// `List<String>` → JSON 文本（对应 Kotlin `Converters.fromStringList`）。
pub fn encode_string_list(items: &[String]) -> String {
    serde_json::to_string(items).unwrap_or_else(|_| "[]".to_string())
}

/// JSON 文本 → `List<String>`（对应 Kotlin `Converters.toStringList`）。
///
/// 容错口径与 org.json 的 `JSONArray.optString(i)` 对齐：
/// 字符串原样；数字/布尔转字面量；null 跳过；数组/对象跳过；非数组整体降级为空列表。
pub fn parse_string_list(raw: Option<&str>) -> Vec<String> {
    let Some(raw) = raw else { return Vec::new() };
    if raw.trim().is_empty() {
        return Vec::new();
    }
    let Ok(Value::Array(items)) = serde_json::from_str::<Value>(raw) else {
        return Vec::new();
    };
    items
        .iter()
        .filter_map(value_as_opt_string)
        .filter(|s| !s.trim().is_empty())
        .collect()
}

/// `List<SnapElement>` → JSON 文本（对应 Kotlin `Converters.fromElements`）。
pub fn encode_elements(items: &[SnapElement]) -> String {
    serde_json::to_string(items).unwrap_or_else(|_| "[]".to_string())
}

/// JSON 文本 → `List<SnapElement>`（对应 Kotlin `Converters.toElements`）。
///
/// 缺失字段用默认值（`optString` → ""，`optBoolean` → false），非对象项跳过。
pub fn parse_elements(raw: Option<&str>) -> Vec<SnapElement> {
    let Some(raw) = raw else { return Vec::new() };
    if raw.trim().is_empty() {
        return Vec::new();
    }
    let Ok(Value::Array(items)) = serde_json::from_str::<Value>(raw) else {
        return Vec::new();
    };
    items
        .iter()
        .filter_map(|item| {
            let Value::Object(map) = item else { return None };
            Some(SnapElement {
                text: map.get("text").map(opt_string).unwrap_or_default(),
                type_: map.get("type").map(opt_string).unwrap_or_default(),
                clickable: match map.get("clickable") {
                    Some(Value::Bool(b)) => *b,
                    Some(Value::String(s)) => s.eq_ignore_ascii_case("true"),
                    _ => false,
                },
                bounds: map.get("bounds").map(opt_string).unwrap_or_default(),
            })
        })
        .collect()
}

/// 逐项取值：字符串原样，数字/布尔转字面量，其余（null、数组、对象）视为「无值」。
fn value_as_opt_string(value: &Value) -> Option<String> {
    match value {
        Value::String(s) => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        Value::Bool(b) => Some(b.to_string()),
        _ => None,
    }
}

/// 单个字段的 `optString`：null → ""，其它按字面量。
fn opt_string(value: &Value) -> String {
    value_as_opt_string(value).unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn string_list_roundtrip() {
        let items = vec!["a".to_string(), "图 1.jpg".to_string()];
        let raw = encode_string_list(&items);
        assert_eq!(raw, r#"["a","图 1.jpg"]"#);
        assert_eq!(parse_string_list(Some(&raw)), items);
    }

    #[test]
    fn string_list_tolerates_junk_like_kotlin() {
        // null / 空串 / 空白 → 空列表
        assert!(parse_string_list(None).is_empty());
        assert!(parse_string_list(Some("")).is_empty());
        assert!(parse_string_list(Some("   ")).is_empty());
        // 损坏 JSON → 空列表（Kotlin 的 runCatching.getOrDefault(emptyList())）
        assert!(parse_string_list(Some("{oops")).is_empty());
        // 非数组 → 空列表
        assert!(parse_string_list(Some(r#"{"a":1}"#)).is_empty());
        // 空白项被跳过、非字符串按字面量、null 跳过
        assert_eq!(
            parse_string_list(Some(r#"["a","", "  ",null,3,true,["x"]]"#)),
            vec!["a".to_string(), "3".to_string(), "true".to_string()]
        );
    }

    #[test]
    fn elements_roundtrip_and_defaults() {
        let items = vec![SnapElement {
            text: "确定".into(),
            type_: "Button".into(),
            clickable: true,
            bounds: "0,0,100,50".into(),
        }];
        let raw = encode_elements(&items);
        assert!(raw.contains(r#""type":"Button""#), "字段名必须和 Kotlin 一致: {raw}");
        assert_eq!(parse_elements(Some(&raw)), items);

        // 缺字段 → 默认值；非对象项跳过
        let parsed = parse_elements(Some(r#"[{"text":"hi"},42,null]"#));
        assert_eq!(parsed.len(), 1);
        assert_eq!(parsed[0].text, "hi");
        assert_eq!(parsed[0].type_, "");
        assert!(!parsed[0].clickable);
        assert_eq!(parsed[0].bounds, "");

        // 损坏数据 → 空列表
        assert!(parse_elements(Some("not json")).is_empty());
    }
}
