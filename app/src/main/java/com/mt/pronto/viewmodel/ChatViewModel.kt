package com.mt.pronto.viewmodel

import android.app.Application
import com.mt.pronto.fairmemory.SceneRestore
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mt.pronto.ALLOWED_CHAT_IMAGE_MIME
import com.mt.pronto.AgentMemory
import com.mt.pronto.AgentPrefs
import com.mt.pronto.AgentStore
import com.mt.pronto.AiAgent
import com.mt.pronto.ChatPersist
import com.mt.pronto.MAX_CHAT_IMAGE_BYTES
import com.mt.pronto.MAX_CHAT_IMAGES
import com.mt.pronto.agent.AgentPhase
import com.mt.pronto.agent.AgentRunState
import com.mt.pronto.agent.AgentRuntime
import com.mt.pronto.data.ConversationContextBuilder
import com.mt.pronto.data.MemoryContextBuilder
import com.mt.pronto.data.MemoryScope
import com.mt.pronto.data.db.MessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** 单条对话消息（仅助手页内存态，落库时转为 AiAgent.ChatMessage）。 */
data class ChatMsg(
    val role: String,
    val content: String,
    val images: List<String> = emptyList(),
    /** 消息时间（epoch ms）：新消息取当前时间，历史载入取 messages.createdAt。 */
    val at: Long = System.currentTimeMillis()
)

/** 待发送图片的准备状态。 */
enum class DraftImageStatus { PROCESSING, READY, FAILED }

/** 输入框中的待发送图片。 */
data class DraftImage(
    val uriString: String,
    val path: String? = null,
    val name: String = "",
    val status: DraftImageStatus = DraftImageStatus.PROCESSING,
    val error: String? = null
)

/**
 * 拾光 页面的不可变 UI 快照。
 */
data class ChatUiState(
    val chatMessages: List<ChatMsg> = emptyList(),
    val chatInput: String = "",
    val isLoading: Boolean = false,
    val modelName: String = "gpt-4o-mini",
    val memories: List<AgentMemory> = emptyList(),
    val draftImages: List<DraftImage> = emptyList(),
    /** 本轮对话的记忆检索范围（全部 / 指定分组 / 指定记忆）。 */
    val scope: MemoryScope = MemoryScope(),
    /** 从历史对话载入时的会话标题；全新对话为 null。 */
    val sessionTitle: String? = null,
    /** Agent 模式：发送按钮会启动一次「规划 → 工具调用 → 答复」的运行，而非单轮对话。 */
    val agentMode: Boolean = false,
    val agent: AgentRunState = AgentRunState()
) {
    /** 普通对话或 Agent 任一在执行，都视为忙碌。 */
    val busy: Boolean get() = isLoading || agent.isActive
}

/**
 * 拾光 页 ViewModel：承载页面全部状态与副作用（对话发送、历史落库、记忆保存）。
 */
class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext = app.applicationContext
    private val store = AgentStore.get(appContext)

    /** Agent 执行引擎：独立于对话状态，UI 通过 StateFlow 订阅运行进度。 */
    private val agentRuntime = AgentRuntime(appContext)

    // 被公平运行内存机制查杀前的对话输入，冷启动后接续
    private val _uiState = MutableStateFlow(ChatUiState(chatInput = SceneRestore.takeChatInput()))
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val toasts: SharedFlow<String> = _toasts

    // ── 落库进度（必须跨重组存活，使用原子变量防退出连发重复插入）──
    private val chatSessionId = AtomicLong(-1L)
    private val historySavedCount = AtomicInteger(0)
    private val persistInFlight = AtomicBoolean(false)
    /** 避免 Agent 失败状态重复追加错误消息。 */
    private val lastAgentErrorRunId = AtomicLong(0L)
    /** 每个进程只提示一次「当前模型可能不支持图片」。 */
    private val visionHintShown = AtomicBoolean(false)

    init {
        _uiState.update {
            it.copy(
                modelName = AgentPrefs.aiModel(appContext),
                agentMode = AgentPrefs.agentMode(appContext)
            )
        }
        // 单一事实来源：Agent 运行状态由 Runtime 推送到 UI 快照，界面不自行推断进度
        viewModelScope.launch {
            agentRuntime.state.collect { run ->
                _uiState.update { it.copy(agent = run) }
                // Agent 失败时补一条可见的助手消息：否则对话页只有一个消失的「思考中」
                if (run.phase == AgentPhase.FAILED &&
                    run.error.isNotBlank() &&
                    lastAgentErrorRunId.getAndSet(run.runId) != run.runId
                ) {
                    _uiState.update { st ->
                        st.copy(
                            chatMessages = st.chatMessages +
                                ChatMsg("assistant", "任务执行失败：${run.error}")
                        )
                    }
                }
            }
        }
    }

    // ── Agent 模式 ──

    fun toggleAgentMode() {
        val next = !_uiState.value.agentMode
        AgentPrefs.setAgentMode(appContext, next)
        _uiState.update { it.copy(agentMode = next) }
    }

    fun cancelAgent() = agentRuntime.cancel()

    /** 清除上一次运行的卡片（不影响已生成的对话消息）。 */
    fun dismissAgentRun() = agentRuntime.reset()

    private fun runAgent(goalText: String, images: List<String>) {
        val snapshot = _uiState.value
        val goal = goalText.ifBlank { "请分析我附上的图片，提炼关键信息并告诉我可以怎么用。" }
        val history = snapshot.chatMessages.takeLast(6).map { it.role to it.content }
        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + ChatMsg("user", goalText, images),
                chatInput = "",
                draftImages = emptyList(),
                // 有图时先让视觉模型读一遍图片，期间显示「正在思考」
                isLoading = images.isNotEmpty()
            )
        }
        if (images.isEmpty()) {
            startAgent(goal, history, emptyList())
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val description = describeImages(goal, images)
            _uiState.update { it.copy(isLoading = false) }
            if (description.isNullOrBlank()) {
                _toasts.tryEmit(
                    "图片识别失败：当前模型可能不支持图片输入，请在 AI 设置中换用视觉模型"
                )
            }
            val enrichedGoal = if (description.isNullOrBlank()) {
                goal
            } else {
                goal + "\n\n用户本次附上的图片内容（已由视觉模型识别）：\n" + description
            }
            startAgent(enrichedGoal, history, images)
        }
    }

    private fun startAgent(
        goal: String,
        history: List<Pair<String, String>>,
        images: List<String>
    ) {
        agentRuntime.start(
            goal = goal,
            history = history,
            sharedImages = images,
            scope = viewModelScope,
            onAnswer = { answer ->
                _uiState.update { st ->
                    st.copy(chatMessages = st.chatMessages + ChatMsg("assistant", answer))
                }
            }
        )
    }

    /**
     * Agent 模式的 LLM 本身只收文本；先把图片交给视觉模型读成文字描述，
     * 再把描述拼进目标，模型才能真正“看到”图片。普通模式则直接把图片放进请求。
     */
    private suspend fun describeImages(question: String, images: List<String>): String? {
        val result = AiAgent.complete(
            context = appContext,
            messages = listOf(
                AiAgent.ChatMessage(
                    role = "user",
                    content = "请先仔细查看这些图片，提取其中的文字、物体、场景和关键信息。" +
                        "用户接下来会问：$question",
                    // 与 image_analyze 工具一致：最多 4 张，避免请求体过大
                    images = images.take(4)
                )
            ),
            systemPrompt = "你是图片内容分析助手。请客观、具体地描述图片，保留关键文字与数字，不要编造。",
            maxTokens = 1000
        )
        val text = (result as? AiAgent.AiResult.Success)?.text?.trim()
        return text?.takeIf { it.isNotBlank() && !looksLikeNoVision(it) }
    }

    /** 判断模型是否在“拒绝看图”（常见于纯文本模型 / 代理丢弃 image part）。 */
    private fun looksLikeNoVision(text: String): Boolean {
        val t = text.lowercase()
        return t.contains("无法查看图片") ||
            t.contains("无法看到图片") ||
            t.contains("无法识别图片") ||
            t.contains("看不到图片") ||
            t.contains("没有收到图片") ||
            t.contains("无法直接查看") ||
            t.contains("cannot view image") ||
            t.contains("can't see the image") ||
            t.contains("unable to view the image")
    }

    // ── 状态变更入口 ──

    fun setChatInput(text: String) {
        _uiState.update { it.copy(chatInput = text) }
    }

    /** 更新记忆检索范围（「检索范围」弹层确认时调用）。 */
    fun setScope(scope: MemoryScope) {
        _uiState.update { it.copy(scope = scope) }
    }

    /**
     * 把一段上下文带入输入框（识记 / 记忆详情页的「问拾光」）：
     * 只填充、不自动发送，用户可编辑后发送，避免误发。
     */
    fun primeChat(text: String) {
        _uiState.update { it.copy(chatInput = text) }
    }

    fun reloadMemories() {
        _uiState.update { it.copy(memories = store.getMemories()) }
    }

    // ── 待发送图片 ──

    /**
     * 追加待发送图片：先做数量 / 格式 / 大小校验（不合规直接提示），
     * 通过后进入 PROCESSING，导入成功转 READY，失败转 FAILED 并可重试。
     */
    fun attachImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        // 相册元信息探测 / 读文件都放 IO：一次选 9 张时不能卡住输入条
        viewModelScope.launch(Dispatchers.IO) {
            val current = _uiState.value.draftImages
            val room = MAX_CHAT_IMAGES - current.size
            if (room <= 0) {
                _toasts.tryEmit("单次最多发送 $MAX_CHAT_IMAGES 张图片")
                return@launch
            }
            val accepted = mutableListOf<String>()
            val rejected = mutableListOf<String>()
            uris.forEach { uri ->
                val key = uri.toString()
                if (current.any { it.uriString == key }) return@forEach
                val (mime, size) = store.probeChatImage(uri)
                val type = mime?.lowercase()
                when {
                    type == null || type !in ALLOWED_CHAT_IMAGE_MIME -> rejected.add("格式不支持")
                    size > MAX_CHAT_IMAGE_BYTES -> rejected.add("超过 5MB")
                    else -> accepted.add(key)
                }
            }
            if (rejected.isNotEmpty()) {
                _toasts.tryEmit(
                    "${rejected.size} 张图片未添加：" + rejected.distinct().joinToString("、") +
                        "（支持 png/jpg/jpeg/gif/webp，单张 ≤ 5MB）"
                )
            }
            val limited = accepted.take(room)
            if (limited.size < accepted.size) {
                _toasts.tryEmit("单次最多 $MAX_CHAT_IMAGES 张，已添加前 ${limited.size} 张")
            }
            if (limited.isEmpty()) return@launch

            val pending = limited.map { DraftImage(uriString = it, name = fileNameOf(it)) }
            _uiState.update { it.copy(draftImages = it.draftImages + pending) }
            if (!visionHintShown.getAndSet(true) &&
                knownTextOnlyModel(AgentPrefs.aiModel(appContext))
            ) {
                _toasts.tryEmit(
                    "当前模型（${AgentPrefs.aiModel(appContext)}）可能不支持图片识别，" +
                        "请到 AI 设置换用视觉模型"
                )
            }
            limited.forEach { key ->
                viewModelScope.launch(Dispatchers.IO) {
                    val path = runCatching {
                        store.importChatImage(Uri.parse(key), extOf(key))
                    }.getOrNull()
                    _uiState.update { st ->
                        st.copy(
                            draftImages = st.draftImages.map { d ->
                                if (d.uriString != key) d
                                else if (path != null) d.copy(
                                    path = path,
                                    status = DraftImageStatus.READY,
                                    error = null
                                )
                                else d.copy(
                                    status = DraftImageStatus.FAILED,
                                    error = "读取失败"
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    fun removeDraftImage(uriString: String) {
        _uiState.update { st ->
            st.copy(draftImages = st.draftImages.filterNot { it.uriString == uriString })
        }
    }

    /** 失败重试：重新走一次导入流程。 */
    fun retryDraftImage(uriString: String) {
        _uiState.update { st ->
            st.copy(
                draftImages = st.draftImages.map {
                    if (it.uriString == uriString) {
                        it.copy(status = DraftImageStatus.PROCESSING, error = null, path = null)
                    } else it
                }
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val path = runCatching {
                store.importChatImage(Uri.parse(uriString), extOf(uriString))
            }.getOrNull()
            _uiState.update { st ->
                st.copy(
                    draftImages = st.draftImages.map { d ->
                        if (d.uriString != uriString) d
                        else if (path != null) {
                            d.copy(path = path, status = DraftImageStatus.READY, error = null)
                        } else {
                            d.copy(status = DraftImageStatus.FAILED, error = "读取失败")
                        }
                    }
                )
            }
        }
    }

    private fun fileNameOf(uriString: String): String =
        uriString.substringAfterLast('/').take(24).ifBlank { "图片" }

    /** 常见纯文本模型：命中时提示用户换视觉模型，不阻断发送。 */
    private fun knownTextOnlyModel(model: String): Boolean {
        val m = model.lowercase()
        if (m.isBlank() || m.contains("vl") || m.contains("vision")) return false
        return m.startsWith("deepseek") ||
            m.startsWith("gpt-3.5") ||
            m.startsWith("qwen-turbo") ||
            m.startsWith("qwen-plus") ||
            m.startsWith("moonshot-v1") ||
            m.startsWith("llama") ||
            m.startsWith("mixtral")
    }

    private fun isAiFailureReply(text: String): Boolean =
        text.startsWith("AI未配置") ||
            text.startsWith("请求失败") ||
            text.startsWith("请求出错") ||
            text.startsWith("AI未返回内容")

    private fun extOf(uriString: String): String {
        val lower = uriString.lowercase()
        return when {
            lower.contains(".png") -> "png"
            lower.contains(".gif") -> "gif"
            lower.contains(".webp") -> "webp"
            lower.contains(".jpeg") -> "jpeg"
            else -> "jpg"
        }
    }

    // ── 对话 ──

    fun sendMessage() {
        val state = _uiState.value
        val text = state.chatInput.trim()
        if (state.busy) return
        val ready = state.draftImages.filter { it.status == DraftImageStatus.READY && it.path != null }
        if (state.draftImages.any { it.status == DraftImageStatus.PROCESSING }) {
            _toasts.tryEmit("图片还在处理中，请稍候")
            return
        }
        if (text.isBlank() && ready.isEmpty()) return
        if (state.draftImages.any { it.status == DraftImageStatus.FAILED }) {
            _toasts.tryEmit("有图片处理失败，请先移除或重试")
            return
        }

        val images = ready.mapNotNull { it.path }
        if (state.agentMode) {
            runAgent(text, images)
            return
        }
        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + ChatMsg("user", text, images),
                chatInput = "",
                draftImages = emptyList()
            )
        }
        requestReply(text)
    }

    /**
     * 重新生成最后一条回答：丢掉末尾的助手消息，用最后一条用户消息重跑一次。
     *
     * 与 [sendMessage] 走同一条请求链路（同样的记忆上下文与检索范围），
     * 只是不新增用户消息；Agent 运行中/正在加载时直接忽略，避免重复请求。
     */
    fun regenerateLastReply() {
        val state = _uiState.value
        if (state.busy) return
        val messages = state.chatMessages
        val lastUserIndex = messages.indexOfLast { it.role == "user" }
        if (lastUserIndex < 0) return
        val prompt = messages[lastUserIndex].content
        // 只保留到这条用户消息为止：末尾若还有助手回复，一并替换掉
        _uiState.update { it.copy(chatMessages = messages.take(lastUserIndex + 1)) }
        requestReply(prompt)
    }

    /** 发送一次请求并追加助手回复；调用方负责先把用户消息放进列表。 */
    private fun requestReply(prompt: String) {
        _uiState.update { it.copy(isLoading = true) }
        val scope = _uiState.value.scope
        viewModelScope.launch(Dispatchers.IO) {
            val images = _uiState.value.chatMessages.lastOrNull { it.role == "user" }?.images
                ?: emptyList()
            // 人格提示词 + 记忆上下文：让助手能基于用户自己的记忆回答
            val basePrompt = AiAgent.buildSystemPrompt(appContext)
            val memoryContext = runCatching {
                MemoryContextBuilder.build(appContext, prompt.ifBlank { "最近记忆" }, scope)
            }.getOrDefault("")
            // 历史对话（Room sessions/messages）仅在「全部记忆」范围下注入：
            // 用户主动缩小到分组/指定记忆时，说明只想基于那部分记忆回答，
            // 此时混入旧对话会越界。当前会话本身由 excludeSessionId 排除，避免自我重复。
            val historyContext = if (scope.mode == MemoryScope.Mode.ALL) {
                runCatching {
                    ConversationContextBuilder.build(
                        context = appContext,
                        query = prompt,
                        excludeSessionId = chatSessionId.get()
                    )
                }.getOrDefault("")
            } else ""
            val systemPrompt = buildString {
                append(basePrompt)
                if (memoryContext.isNotBlank()) append("\n\n").append(memoryContext)
                if (historyContext.isNotBlank()) append("\n\n").append(historyContext)
            }
            val messages = _uiState.value.chatMessages.map { m ->
                AiAgent.ChatMessage(m.role, m.content, m.images)
            }
            val reply = AiAgent.chat(appContext, messages, systemPrompt)
            if (images.isNotEmpty() &&
                (isAiFailureReply(reply) || looksLikeNoVision(reply))
            ) {
                _toasts.tryEmit(
                    "图片识别请求失败：请确认当前模型支持视觉输入（如 gpt-4o / qwen-vl）"
                )
            }
            _uiState.update { st ->
                st.copy(
                    chatMessages = st.chatMessages + ChatMsg("assistant", reply),
                    isLoading = false
                )
            }
        }
    }

    /**
     * 载入一条历史会话继续对话。
     *
     * 同时把落库游标推进到「该会话 id + 已有消息数」，
     * 这样后续新消息会**追加到同一会话**，而不是新建一条重复记录。
     */
    fun openSession(sessionId: Long, title: String, messages: List<MessageEntity>) {
        if (sessionId <= 0L) return
        val current = _uiState.value.chatMessages
        val savedCount = historySavedCount.get()
        val currentSession = chatSessionId.get()
        viewModelScope.launch(Dispatchers.IO) {
            // 先把当前尚未落库的对话存好，避免被历史会话覆盖而丢失
            if (current.size > savedCount) {
                runCatching {
                    ChatPersist.persist(
                        context = appContext,
                        sessionId = currentSession,
                        allMessages = current.map { AiAgent.ChatMessage(it.role, it.content, it.images) },
                        historySavedCount = savedCount
                    )
                }.onSuccess { result ->
                    if (result.sessionId > 0) chatSessionId.set(result.sessionId)
                    historySavedCount.set(result.historySavedCount)
                }
            }
            // 切换到目标会话：游标同步到「该会话 + 已有条数」，后续消息继续追加
            chatSessionId.set(sessionId)
            historySavedCount.set(messages.size)
            _uiState.update {
                it.copy(
                    chatMessages = messages.map { m -> ChatMsg(m.role, m.content, m.images, m.createdAt) },
                    chatInput = "",
                    draftImages = emptyList(),
                    isLoading = false,
                    sessionTitle = title.takeIf { t -> t.isNotBlank() }
                )
            }
        }
    }

    // ── 持久化（对话历史）──

    fun flushChatHistorySync() {
        persist(manual = false)
    }

    /**
     * 持久化对话。[manual] 为 true 时弹 Toast；为 false（退出/切后台）时静默保存。
     * 单飞锁保证退出连发不重复插入。
     */
    fun persistChat(manual: Boolean) {
        persist(manual)
    }

    /** 离开对话页时静默保存；遵循「对话自动保存」偏好（默认开启）。 */
    fun autoSaveChat() {
        if (!AgentPrefs.autoSaveChat(appContext)) return
        persist(manual = false)
    }

    private fun persist(manual: Boolean) {
        val messages = _uiState.value.chatMessages
        if (messages.isEmpty()) {
            if (manual) _toasts.tryEmit("没有对话记录")
            return
        }
        if (messages.size <= historySavedCount.get()) {
            if (manual) _toasts.tryEmit("对话已全部保存")
            return
        }
        if (!persistInFlight.compareAndSet(false, true)) return

        val snapshot = messages.map { AiAgent.ChatMessage(it.role, it.content, it.images) }
        val sessionAtStart = chatSessionId.get()
        val historyAtStart = historySavedCount.get()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = ChatPersist.persist(
                    context = appContext,
                    sessionId = sessionAtStart,
                    allMessages = snapshot,
                    historySavedCount = historyAtStart
                )
                if (result.sessionId > 0) chatSessionId.set(result.sessionId)
                historySavedCount.set(result.historySavedCount)
                persistInFlight.set(false)
                if (manual) _toasts.tryEmit("已保存对话到历史")
            } catch (e: Exception) {
                persistInFlight.set(false)
                if (manual) _toasts.tryEmit("保存失败: ${e.message}")
            }
        }
    }

    // ── 记忆（替代日记）──

    /** 把当前对话保存为一条记忆。 */
    fun saveChatAsMemory() {
        val msgs = _uiState.value.chatMessages
        if (msgs.isEmpty()) {
            _toasts.tryEmit("没有对话内容")
            return
        }
        val title = msgs.firstOrNull { it.role == "user" && it.content.isNotBlank() }
            ?.content?.trim()?.replace('\n', ' ')?.take(20)
            ?: "记忆"
        val content = msgs.joinToString("\n\n") { line ->
            (if (line.role == "user") "我：" else "拾光：") + line.content
        }
        store.saveMemory(title, content, source = "chat")
        _uiState.update { it.copy(memories = store.getMemories()) }
        _toasts.tryEmit("已保存到记忆")
    }
}
