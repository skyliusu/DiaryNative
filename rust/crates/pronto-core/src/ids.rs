//! 记忆主键分配（纯逻辑，host 可直接单测）。
//!
//! Room 的软删只把 `deletedAt` 置位、行仍占着 `memories` 的主键；而 UI 侧快照只含
//! 未删除行。若只按「可见行 max+1」分配新 id，撞上回收站里的行就会报
//! `UNIQUE constraint failed: memories.id`（从系统明文备份恢复时实测）。所以能读到
//! 库的实现要提供真实水位（`SELECT COALESCE(MAX(id),0)+1 FROM memories`），与本地
//! 镜像水位取较大者。

use crate::model::Memory;

/// 在「库水位」和「本地镜像水位」之间取舍：库水位更高时用库水位。
pub fn pick_memory_id(db_next: Option<i64>, local_next: i64) -> i64 {
    match db_next {
        Some(db) if db > local_next => db,
        _ => local_next,
    }
}

/// 本地镜像水位：可见记忆 id 的 max+1（空库从 1 开始）。
pub fn local_memory_floor(memories: &[Memory]) -> i64 {
    memories
        .iter()
        .map(|m| m.id)
        .max()
        .unwrap_or(0)
        .saturating_add(1)
        .max(1)
}

/// 新记忆 id：库水位与本地镜像水位的较大者；读不到库时用本地镜像水位。
pub fn next_memory_id(memories: &[Memory], db_next: Option<i64>) -> i64 {
    pick_memory_id(db_next, local_memory_floor(memories))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn memory(id: i64) -> Memory {
        Memory {
            id,
            ..Default::default()
        }
    }

    #[test]
    fn picks_db_watermark_when_higher() {
        // 软删行占着 1..9 的主键、本地只有 1..3：必须用库水位 9。
        assert_eq!(pick_memory_id(Some(10), 4), 10);
        assert_eq!(next_memory_id(&[memory(1), memory(3)], Some(10)), 10);
    }

    #[test]
    fn does_not_hop_when_equal() {
        // 库水位 == 镜像水位时不重复抬升，否则每恢复一条就多跳一格。
        assert_eq!(pick_memory_id(Some(4), 4), 4);
        assert_eq!(next_memory_id(&[memory(3)], Some(4)), 4);
    }

    #[test]
    fn falls_back_when_db_lagging_or_absent() {
        assert_eq!(pick_memory_id(Some(1), 4), 4);
        assert_eq!(next_memory_id(&[memory(7)], None), 8);
        assert_eq!(next_memory_id(&[], None), 1);
    }
}
