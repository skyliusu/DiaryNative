package com.mt.pronto.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MessageEntity
import com.mt.pronto.data.db.SessionEntity
import com.mt.pronto.data.repository.SessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 列表卡片：会话元信息 + 消息数 + 最后一条内容摘要。 */
data class ConversationCard(
    val session: SessionEntity,
    val messageCount: Int,
    val preview: String
)

data class ConversationHistoryUiState(
    val cards: List<ConversationCard> = emptyList(),
    val loading: Boolean = true,
    /** 非空表示正在看某条会话的详情。 */
    val selected: SessionEntity? = null,
    val messages: List<MessageEntity> = emptyList(),
    val detailLoading: Boolean = false
)

/**
 * 历史对话页 ViewModel。
 *
 * 数据来源与 [com.mt.pronto.data.ConversationContextBuilder] 一致：
 * Room 的 `sessions` / `messages`，通过 [SessionRepository] 读取。
 * 只做「列出 + 查看 + 删除」，写入仍由对话页的 `ChatPersist` 负责。
 */
class ConversationHistoryViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext = app.applicationContext

    /**
     * 延迟到 IO 线程再建库：`AppDatabase.get()` 首次会跑旧 JSON 迁移（runBlocking），
     * 不能放在 ViewModel 构造期的主线程上。
     */
    private val repo: SessionRepository by lazy {
        val db = AppDatabase.get(appContext)
        SessionRepository(db.sessionDao(), db.messageDao())
    }

    private val _uiState = MutableStateFlow(ConversationHistoryUiState())
    val uiState: StateFlow<ConversationHistoryUiState> = _uiState.asStateFlow()

    /** 重新加载会话列表（由打开历史页时调用，保证刚保存的对话立刻可见）。 */
    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            val cards = loadCards()
            _uiState.update { it.copy(cards = cards, loading = false) }
        }
    }

    fun open(session: SessionEntity) {
        _uiState.update {
            it.copy(selected = session, messages = emptyList(), detailLoading = true)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val messages = runCatching { repo.messages(session.id) }.getOrDefault(emptyList())
            _uiState.update { it.copy(messages = messages, detailLoading = false) }
        }
    }

    fun closeDetail() {
        _uiState.update { it.copy(selected = null, messages = emptyList(), detailLoading = false) }
    }

    fun delete(sessionId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repo.delete(sessionId) }
            val cards = loadCards()
            val current = _uiState.value
            val stillThere = current.selected?.id == sessionId
            _uiState.update {
                it.copy(
                    cards = cards,
                    loading = false,
                    selected = if (stillThere) null else it.selected,
                    messages = if (stillThere) emptyList() else it.messages,
                    detailLoading = false
                )
            }
        }
    }

    private suspend fun loadCards(): List<ConversationCard> {
        val sessions = runCatching { repo.all() }.getOrDefault(emptyList())
        // 最多取 100 条；每条只查「条数 + 最后一条」，不整段载入消息
        return sessions.take(100).map { session ->
            val count = runCatching { repo.messageCount(session.id) }.getOrDefault(0)
            val last = runCatching { repo.lastMessage(session.id) }.getOrNull()
            ConversationCard(
                session = session,
                messageCount = count,
                preview = previewOf(last)
            )
        }
    }

    private fun previewOf(last: MessageEntity?): String {
        val content = last?.content?.takeIf { it.isNotBlank() } ?: return ""
        val oneLine = content.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= 64) oneLine else oneLine.take(64) + "…"
    }
}
