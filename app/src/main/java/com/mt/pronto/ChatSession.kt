package com.mt.pronto

import com.mt.pronto.data.db.MessageEntity
import com.mt.pronto.data.db.SessionEntity

/**
 * 会话与消息：直接用 Room 实体，避免「Entity ↔ Domain」双份模型。
 * 保持原有类型名，业务代码无需改动。
 */
typealias ChatSession = SessionEntity

typealias ChatMessageRecord = MessageEntity
