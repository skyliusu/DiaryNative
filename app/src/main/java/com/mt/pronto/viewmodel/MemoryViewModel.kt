package com.mt.pronto.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mt.pronto.AgentPrefs
import com.mt.pronto.AgentStore
import com.mt.pronto.AiAgent
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.data.db.SessionEntity
import com.mt.pronto.data.db.SnapEntity
import com.mt.pronto.data.repository.GroupRepository
import com.mt.pronto.data.repository.MemoryRepository
import com.mt.pronto.notification.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

private const val TRASH_UNDO_MS = 5_000L
private const val TRASH_RETENTION_MS = 30L * 24 * 60 * 60 * 1000

/** 全局搜索结果：记忆 / 对话 / 识记。 */
data class GlobalSearchResult(
    val memories: List<MemoryEntity> = emptyList(),
    val sessions: List<SessionEntity> = emptyList(),
    val snaps: List<SnapEntity> = emptyList()
)

/** 一次删除后的撤销信息：同一 token 防止旧的 5 秒计时清掉新删除。 */
data class TrashUndo(
    val token: Long,
    val ids: List<Long>,
    val count: Int
)

/**
 * 进程级撤销总线：详情页可能运行在独立 Activity / 独立 ViewModel，
 * 用单例保证「在哪删的，首页都能看到撤销条」。
 */
object TrashUndoBus {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<TrashUndo?>(null)
    val state: StateFlow<TrashUndo?> = _state.asStateFlow()

    fun offer(ids: List<Long>) {
        if (ids.isEmpty()) return
        val token = System.currentTimeMillis()
        _state.value = TrashUndo(token, ids, ids.size)
        scope.launch {
            delay(TRASH_UNDO_MS)
            if (_state.value?.token == token) _state.value = null
        }
    }

    fun clear() {
        _state.value = null
    }
}

/**
 * 记忆助手主页（记忆 / 分组 / 提醒事项）共享 ViewModel：
 * 持有记忆列表、分组筛选、归档视图与全部写操作。
 */
class MemoryViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext = app.applicationContext
    private val db = AppDatabase.get(appContext)
    private val memoryRepo = MemoryRepository(db.memoryDao())
    private val groupRepo = GroupRepository(db.groupDao(), db.memoryDao())
    private val store = AgentStore.get(appContext)

    init {
        // 应用启动 / 升级后恢复未触发的提醒（幂等：同一记忆重复排程会覆盖旧闹钟）
        viewModelScope.launch(Dispatchers.IO) {
            ReminderScheduler.rescheduleAll(appContext)
        }
        // 回收站保留 30 天：每次进程启动清一次过期条目（含图片文件）
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { purgeExpiredTrash() }
        }
        // 注意：这里只能用 appContext 之类的已初始化成员。
        // 属性初始化器按声明顺序执行，本 init 块位于下方各 StateFlow 之前，
        // 此时访问 privacyEnabled 等属性会读到 null 并直接崩溃。
    }

    // ── 视图状态 ──

    /** 记忆页筛选分类："" = 全部，其余为 MemorySection.id。 */
    private val _sectionFilter = MutableStateFlow("")
    val sectionFilter: StateFlow<String> = _sectionFilter.asStateFlow()

    /** 记忆页筛选分组：null = 不按分组筛选。 */
    private val _groupFilter = MutableStateFlow<Long?>(null)
    val groupFilter: StateFlow<Long?> = _groupFilter.asStateFlow()

    /** 是否查看「已归档记忆」。 */
    private val _showArchived = MutableStateFlow(false)
    val showArchived: StateFlow<Boolean> = _showArchived.asStateFlow()

    /** 隐私记忆功能开关（响应式：设置页关闭后立即生效，无需重进页面）。 */
    val privacyEnabled: StateFlow<Boolean> = AgentPrefs.observePrivacyMemoryOn(appContext)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AgentPrefs.privacyMemoryOn(appContext))

    /** 当前是否已设置 PIN（响应式）。 */
    val hasPin: StateFlow<Boolean> = AgentPrefs.observeHasPin(appContext)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AgentPrefs.hasAppLockPin(appContext))

    /** 记忆列表（按分组筛选；归档视图时展示已归档）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    val memories: StateFlow<List<MemoryEntity>> =
        combine(_showArchived, _sectionFilter, _groupFilter, privacyEnabled) {
                archived, section, group, privacyOn ->
            MemoryFilter(archived, section, group, privacyOn)
        }
            .flatMapLatest { f ->
                val base = if (f.archived) memoryRepo.observeArchived() else memoryRepo.observeActive()
                base.map { list ->
                    list.asSequence()
                        .filter { f.group == null || it.groupId == f.group }
                        .filter {
                            f.section.isBlank() ||
                                MemorySections.sectionIdOfCategory(it.category) == f.section
                        }
                        // 隐私记忆只出现在独立空间；普通记忆页始终排除
                        .filter { !(f.privacyOn && it.privacy) }
                        // 实时动态置顶，其余按更新时间倒序
                        .sortedWith(
                            compareByDescending<MemoryEntity> { it.realtime }
                                .thenByDescending { it.updatedAt }
                        )
                        .toList()
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 回收站：所有软删除记忆（隐私条目由 UI 验证后展示）。 */
    val trash: StateFlow<List<MemoryEntity>> = memoryRepo.observeTrash()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 最近一次删除的撤销信息；跨 Activity / ViewModel 共享，5 秒后自动消失。 */
    val lastTrash: StateFlow<TrashUndo?> = TrashUndoBus.state

    /** 独立隐私空间：包含已归档的隐私记忆，普通记忆页永远不展示。 */
    val privacyMemories: StateFlow<List<MemoryEntity>> =
        combine(memoryRepo.observeActive(), memoryRepo.observeArchived()) { active, archived ->
            (active + archived)
                .filter { it.privacy }
                .sortedWith(
                    compareByDescending<MemoryEntity> { it.realtime }
                        .thenByDescending { it.updatedAt }
                )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 分组列表。 */
    val groups: StateFlow<List<GroupEntity>> = groupRepo.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 提醒事项：有提醒时间的未归档记忆。 */
    val reminders: StateFlow<List<MemoryEntity>> = memoryRepo.observeReminders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 全部未归档记忆（不受分组/分类筛选影响）：供分组计数与「检索范围」选择使用。 */
    val activeMemories: StateFlow<List<MemoryEntity>> = memoryRepo.observeActive()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setSectionFilter(sectionId: String) {
        _sectionFilter.value = sectionId
    }

    fun setShowArchived(show: Boolean) {
        _showArchived.value = show
    }

    /** 按分组筛选记忆页；传 null 清除筛选。 */
    fun setGroupFilter(groupId: Long?) {
        _groupFilter.value = groupId
    }

    /** 按 id 取单条记忆（供通知 / 超级岛深链打开详情）。 */
    suspend fun getMemory(id: Long): MemoryEntity? = memoryRepo.byId(id)

    /** 详情页实时观察单条记忆：编辑 / 实时 / 隐私 / 提醒变更后自动刷新。 */
    fun observeMemory(id: Long): Flow<MemoryEntity?> = memoryRepo.observeById(id)

    // ── 记忆写操作 ──

    /**
     * 新建记忆。content 非空即存；images 为已落盘的本地路径；
     * category 为 MemoryCategory.id；reminderAt 0 = 无提醒。
     */
    fun addMemory(
        content: String,
        title: String = "",
        categoryId: String,
        images: List<String>,
        realtime: Boolean,
        reminderAt: Long,
        groupId: Long = 0L,
        reminderLeadMin: Int = 0,
        reminderRepeat: Int = 0,
        privacy: Boolean = false,
        tags: List<String> = emptyList(),
        birthday: String = "",
        onDone: (Boolean) -> Unit = {}
    ) {
        val text = content.trim()
        if (text.isEmpty() && images.isEmpty()) {
            onDone(false)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val fallbackTitle = text.lineSequence().firstOrNull { it.isNotBlank() }
                ?.take(24) ?: MemorySections.labelOf(categoryId)
            val finalTitle = title.trim().take(40).ifBlank { fallbackTitle }
            val memory = MemoryEntity(
                id = memoryRepo.nextId(),
                title = finalTitle,
                content = text,
                createdAt = now,
                updatedAt = now,
                images = images,
                source = "manual",
                category = categoryId,
                groupId = groupId,
                reminderAt = reminderAt,
                reminderLeadMin = reminderLeadMin,
                reminderRepeat = reminderRepeat,
                realtime = realtime,
                privacy = privacy,
                tags = normalizeTags(tags),
                birthday = birthday
            )
            memoryRepo.saveFull(memory)
            ReminderScheduler.schedule(appContext, memory)
            withContext(Dispatchers.Main) { onDone(true) }
        }
    }

    fun updateMemory(
        id: Long,
        content: String,
        title: String = "",
        categoryId: String,
        images: List<String>,
        realtime: Boolean,
        reminderAt: Long,
        groupId: Long = 0L,
        reminderLeadMin: Int = 0,
        reminderRepeat: Int = 0,
        privacy: Boolean = false,
        tags: List<String> = emptyList(),
        birthday: String = "",
        onDone: (Boolean) -> Unit = {}
    ) {
        val text = content.trim()
        viewModelScope.launch(Dispatchers.IO) {
            val current = memoryRepo.byId(id)
            if (current == null) {
                withContext(Dispatchers.Main) { onDone(false) }
                return@launch
            }
            val fallbackTitle = text.lineSequence().firstOrNull { it.isNotBlank() }
                ?.take(24) ?: current.title
            val updated = current.copy(
                content = text,
                title = title.trim().take(40).ifBlank { fallbackTitle },
                category = categoryId,
                images = images,
                realtime = realtime,
                reminderAt = reminderAt,
                reminderLeadMin = reminderLeadMin,
                reminderRepeat = reminderRepeat,
                groupId = groupId,
                privacy = privacy,
                tags = normalizeTags(tags),
                birthday = birthday,
                updatedAt = System.currentTimeMillis()
            )
            memoryRepo.saveFull(updated)
            if (updated.hasReminder) ReminderScheduler.schedule(appContext, updated)
            else ReminderScheduler.cancel(appContext, updated.id)
            withContext(Dispatchers.Main) { onDone(true) }
        }
    }

    /**
     * 用 AI 为记忆生成标题：结合正文（最多 2000 字）与图片（最多 4 张）。
     * 失败 / 未配置返回 null，由表单给出提示；不自动保存。
     */
    suspend fun generateMemoryTitle(content: String, images: List<String>): String? {
        val text = content.trim()
        if (text.isBlank() && images.isEmpty()) return null
        // 有正文时只用文本生成：避免给纯文本模型附带图片导致整个请求失败；
        // 只有在「图片-only 记忆」时才把图片交给视觉模型。
        val titleImages = if (text.isBlank()) images.take(4) else emptyList()
        val prompt = buildString {
            if (text.isNotBlank()) {
                append("记忆正文：\n")
                append(text.take(2000))
                append("\n\n")
            }
            if (titleImages.isNotEmpty()) append("请结合附带的图片。\n")
            append("请为这条记忆生成标题。")
        }
        val result = AiAgent.complete(
            context = appContext,
            messages = listOf(
                AiAgent.ChatMessage(
                    role = "user",
                    content = prompt,
                    images = titleImages
                )
            ),
            systemPrompt = "你是拾光的标题助手。只输出一个中文标题，6-16 个字，具体、有信息量。" +
                "不要引号、不要句号、不要“标题：”前缀，不要解释。",
            temperature = 0.4,
            maxTokens = 80
        )
        val raw = (result as? AiAgent.AiResult.Success)?.text ?: return null
        // 纯文本模型对图片-only 请求常见的“拒绝看图”答复不能当成标题
        val noVision = listOf(
            "无法查看图片", "无法看到图片", "无法识别图片",
            "没有收到图片", "看不到图片",
            "cannot view image", "can't see the image", "unable to view the image"
        )
        if (noVision.any { raw.contains(it, ignoreCase = true) }) return null
        return cleanGeneratedTitle(raw)
    }

    private fun cleanGeneratedTitle(raw: String): String? {
        val line = raw.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() }
            ?: return null
        var title = line
            .removePrefix("标题：")
            .removePrefix("标题:")
            .replace("**", "")
            .trim()
            .removePrefix("- ")
            .removePrefix("* ")
            .replace(Regex("^\\d+[.、]\\s*"), "")
            .trim()
        title = title.trim('"', '“', '”', '「', '」', '《', '》', '\'', '‘', '’', '.', '。', '!', '！')
            .trim()
        if (title.length > 40) title = title.take(40).trim()
        return title.takeIf { it.isNotBlank() }
    }

    private fun normalizeTags(tags: List<String>): List<String> =
        tags.asSequence()
            .map { it.trim().take(24) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(12)
            .toList()

    fun setTags(id: Long, tags: List<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryRepo.setTags(id, normalizeTags(tags))
        }
    }

    fun setImageLabels(id: Long, labels: List<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryRepo.setImageLabels(
                id,
                labels.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(24)
            )
        }
    }

    /** 批量移动分组。 */
    fun moveToGroup(ids: Collection<Long>, groupId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            ids.distinct().forEach { memoryRepo.setGroup(it, groupId) }
        }
    }

    /** 文档扫描：多页图片 → AI 提取文字（需视觉模型）。 */
    suspend fun recognizeDocumentText(images: List<String>): String? {
        if (images.isEmpty()) return null
        val result = AiAgent.complete(
            context = appContext,
            messages = listOf(
                AiAgent.ChatMessage(
                    role = "user",
                    content = "请逐页提取这些图片里的全部文字，保持原有标题、段落和列表结构；" +
                        "不要总结、不要解释；如果某页没有文字就跳过该页。",
                    images = images.take(9)
                )
            ),
            systemPrompt = "你是文字识别助手。只输出识别出的正文，不要添加任何说明。",
            temperature = 0.1,
            maxTokens = 2400
        )
        return (result as? AiAgent.AiResult.Success)?.text?.trim()?.takeIf { it.isNotBlank() }
    }

    /** AI 周报 / 月报：返回 Markdown 文本。 */
    suspend fun generateReport(days: Int): String? {
        val since = System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
        val privacyOn = AgentPrefs.privacyMemoryOn(appContext)
        val items = allActive()
            .asSequence()
            .filter { it.createdAt >= since }
            .filter { !(privacyOn && it.privacy) }
            .sortedBy { it.createdAt }
            .toList()
        if (items.isEmpty()) return null
        val digest = buildString {
            items.take(60).forEach { m ->
                append("#${m.id} ${m.title}\n")
                append(m.content.take(160).replace("\n", " "))
                if (m.tags.isNotEmpty()) append("｜标签：").append(m.tags.joinToString("、"))
                append("\n\n")
            }
        }
        val result = AiAgent.complete(
            context = appContext,
            messages = listOf(
                AiAgent.ChatMessage(
                    role = "user",
                    content = "周期：最近 $days 天；共 ${items.size} 条记忆。\n\n$digest\n" +
                        "请写一份中文总结，包含：1) 这段时间记录了什么 2) 情绪与主题 3) " +
                        "未完成 / 值得跟进的事 4) 一句具体建议。引用记忆时用「记忆 #id」。"
                )
            ),
            systemPrompt = "你是拾光的回顾助手。用中文 Markdown 输出，具体、克制，不要编造没有记录的事。",
            temperature = 0.5,
            maxTokens = 1200
        )
        return (result as? AiAgent.AiResult.Success)?.text?.trim()?.takeIf { it.isNotBlank() }
    }

    /** 本地 + 对话 + 识记的全局搜索。 */
    suspend fun searchGlobal(query: String): GlobalSearchResult {
        val q = query.trim()
        if (q.isBlank()) return GlobalSearchResult()
        val privacyOn = AgentPrefs.privacyMemoryOn(appContext)
        val memories = memoryRepo.search(q).filter { !(privacyOn && it.privacy) }
        val sessionIds = (
            db.sessionDao().searchByTitle(q).map { it.id } +
                db.messageDao().sessionIdsMatching(q)
            ).distinct()
        val sessions = if (sessionIds.isEmpty()) emptyList() else db.sessionDao().byIds(sessionIds)
        val snaps = db.snapDao().search(q)
        return GlobalSearchResult(memories, sessions, snaps)
    }

    /**
     * AI 语义搜索：把候选记忆的标题 / 摘要 / 标签交给模型，返回匹配 id。
     * 适合“上个月和朋友吃饭的那家店”这类不含关键词的查询。
     */
    suspend fun semanticSearchMemories(query: String): List<MemoryEntity> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val privacyOn = AgentPrefs.privacyMemoryOn(appContext)
        val candidates = allActive()
            .asSequence()
            .filter { !(privacyOn && it.privacy) }
            .take(80)
            .toList()
        if (candidates.isEmpty()) return emptyList()
        val digest = candidates.joinToString("\n") { m ->
            "#${m.id}｜${m.title}｜${m.content.take(90).replace("\n", " ")}" +
                if (m.tags.isNotEmpty()) "｜${m.tags.joinToString("、")}" else ""
        }
        val result = AiAgent.complete(
            context = appContext,
            messages = listOf(
                AiAgent.ChatMessage(
                    role = "user",
                    content = "查询：$q\n\n候选记忆：\n$digest\n\n" +
                        "只输出与查询语义最相关的记忆 id 的 JSON 数组，例如 [12,8]；" +
                        "没有匹配就输出 []，不要解释。"
                )
            ),
            systemPrompt = "你是记忆检索器。只能从候选 id 中选，不要编造 id。",
            temperature = 0.1,
            maxTokens = 160
        )
        val raw = (result as? AiAgent.AiResult.Success)?.text ?: return emptyList()
        val ids: List<Long> = runCatching {
            val json = raw.substringAfter('[', "[").substringBeforeLast(']', "]")
            val arr = JSONArray("[$json]")
            (0 until arr.length()).mapNotNull { idx ->
                arr.optLong(idx).takeIf { it > 0L }
            }
        }.getOrDefault(emptyList())
        if (ids.isEmpty()) return emptyList()
        return candidates.filter { it.id in ids }
    }

    /** 以图搜：把用户选的图片交给视觉模型生成关键词。 */
    suspend fun describeImageForSearch(uri: Uri): String? {
        val path = importImage(uri) ?: return null
        val result = AiAgent.complete(
            context = appContext,
            messages = listOf(
                AiAgent.ChatMessage(
                    role = "user",
                    content = "用 12 个以内的关键词描述这张图片的主体、场景、物品和文字，" +
                        "只输出关键词，用逗号分隔，不要解释。",
                    images = listOf(path)
                )
            ),
            systemPrompt = "你是图片检索关键词助手。",
            temperature = 0.2,
            maxTokens = 80
        )
        return (result as? AiAgent.AiResult.Success)?.text?.trim()?.takeIf { it.isNotBlank() }
    }

    /**
     * 给带图记忆生成图片描述索引（供以图搜 / 语义搜）。一次只处理 limit 条，避免长任务。
     */
    suspend fun buildImageIndex(limit: Int = 10, onProgress: (Int, Int) -> Unit = { _, _ -> }): Int {
        val privacyOn = AgentPrefs.privacyMemoryOn(appContext)
        val targets = allActive()
            .filter { it.images.isNotEmpty() && it.imageLabels.isEmpty() }
            .filter { !(privacyOn && it.privacy) }
            .take(limit)
        var done = 0
        targets.forEach { memory ->
            withContext(Dispatchers.Main) { onProgress(done, targets.size) }
            val path = memory.images.firstOrNull() ?: return@forEach
            val result = AiAgent.complete(
                context = appContext,
                messages = listOf(
                    AiAgent.ChatMessage(
                        role = "user",
                        content = "用 16 个以内的关键词描述这张图片的主体、场景、物品、文字和地点线索，" +
                            "只输出关键词，用逗号分隔。",
                        images = listOf(path)
                    )
                ),
                systemPrompt = "你是图片索引助手。",
                temperature = 0.2,
                maxTokens = 100
            )
            val text = (result as? AiAgent.AiResult.Success)?.text?.trim().orEmpty()
            if (text.isNotBlank()) {
                val labels = text.split(',', '，', '、', '\n')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .take(24)
                memoryRepo.setImageLabels(memory.id, labels)
                done++
            }
        }
        withContext(Dispatchers.Main) { onProgress(done, targets.size) }
        return done
    }

    private suspend fun allActive(): List<MemoryEntity> = memoryRepo.allActive()

    /** 删除单条：移入回收站，5 秒内可撤销。 */
    fun deleteMemory(id: Long) = deleteMemories(listOf(id))

    /** 批量删除：移入回收站，5 秒内可撤销。 */
    fun deleteMemories(ids: Collection<Long>) {
        val unique = ids.distinct()
        if (unique.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            unique.forEach {
                ReminderScheduler.cancel(appContext, it)
                memoryRepo.softDelete(it)
            }
            TrashUndoBus.offer(unique)
        }
    }

    /** 撤销删除 / 从回收站恢复。 */
    fun restoreMemories(ids: Collection<Long>) {
        val unique = ids.distinct()
        if (unique.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            unique.forEach { id ->
                val memory = memoryRepo.restore(id) ?: return@forEach
                if (memory.hasReminder && !memory.archived) {
                    ReminderScheduler.schedule(appContext, memory)
                }
            }
            TrashUndoBus.clear()
        }
    }

    fun restoreMemory(id: Long) = restoreMemories(listOf(id))

    /** 彻底删除单条（连同图片），不可恢复。 */
    fun purgeMemory(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            store.deleteMemory(id)
            if (TrashUndoBus.state.value?.ids?.contains(id) == true) TrashUndoBus.clear()
        }
    }

    /** 清空回收站。 */
    fun emptyTrash() {
        viewModelScope.launch(Dispatchers.IO) {
            memoryRepo.observeTrash().first().forEach { store.deleteMemory(it.id) }
            TrashUndoBus.clear()
        }
    }

    /** 回收站 30 天自动清理（只删过期的，包含隐私记忆与图片）。 */
    private suspend fun purgeExpiredTrash() {
        val cutoff = System.currentTimeMillis() - TRASH_RETENTION_MS
        memoryRepo.trashOlderThan(cutoff).forEach { store.deleteMemory(it.id) }
    }

    fun clearTrashUndo() {
        TrashUndoBus.clear()
    }

    /** 详情页删除单张图片（AI / 分享批量加入的图片也能删）。文件保留在私有目录，不影响其他记忆。 */
    fun removeImage(id: Long, path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val current = memoryRepo.byId(id) ?: return@launch
            if (path !in current.images) return@launch
            val next = current.images.filterNot { it == path }
            memoryRepo.saveFull(
                current.copy(
                    images = next,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun setArchived(id: Long, archived: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryRepo.setArchived(id, archived)
            val memory = memoryRepo.byId(id)
            if (memory == null || archived) {
                // 归档即静音：取消待触发的提醒
                ReminderScheduler.cancel(appContext, id)
            } else if (memory.hasReminder) {
                ReminderScheduler.schedule(appContext, memory)
            }
        }
    }

    /** 清空已归档记忆：彻底删除。 */
    fun deleteAllArchived() {
        viewModelScope.launch(Dispatchers.IO) {
            memoryRepo.observeArchived().first().forEach {
                ReminderScheduler.cancel(appContext, it.id)
                memoryRepo.delete(it.id)
            }
        }
    }

    /** 设置提醒时间（0 = 清除）。 */
    fun setReminder(id: Long, reminderAt: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryRepo.setReminder(id, reminderAt)
            val memory = memoryRepo.byId(id)
            if (memory != null && memory.hasReminder && !memory.archived) {
                ReminderScheduler.schedule(appContext, memory)
            } else {
                ReminderScheduler.cancel(appContext, id)
            }
        }
    }

    /** 详情页：保存完整提醒规则（时刻 + 提前量 + 重复）。 */
    fun setReminderSchedule(id: Long, at: Long, leadMin: Int, repeat: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryRepo.setReminderSchedule(id, at, leadMin, repeat)
            val memory = memoryRepo.byId(id)
            if (memory != null && memory.hasReminder && !memory.archived) {
                ReminderScheduler.schedule(appContext, memory)
            } else {
                ReminderScheduler.cancel(appContext, id)
            }
        }
    }

    /** 详情页：实时动态开关。 */
    fun setRealtime(id: Long, realtime: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { memoryRepo.setRealtime(id, realtime) }
    }

    /** 详情页：隐私记忆开关。 */
    fun setPrivacy(id: Long, privacy: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { memoryRepo.setPrivacy(id, privacy) }
    }

    // ── 图片导入（编辑器「添加图片」）──

    /** 把相册 URI 复制进应用私有目录，返回本地路径；失败返回 null。 */
    suspend fun importImage(uri: Uri): String? = withContext(Dispatchers.IO) {
        val lower = uri.toString().lowercase()
        val ext = when {
            lower.contains(".png") -> "png"
            lower.contains(".gif") -> "gif"
            lower.contains(".webp") -> "webp"
            lower.contains(".jpeg") -> "jpeg"
            else -> "jpg"
        }
        runCatching { store.importChatImage(uri, ext) }.getOrNull()
    }

    // ── 分组写操作 ──

    fun createGroup(name: String, onDone: (Boolean) -> Unit = {}) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            onDone(false)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            groupRepo.create(trimmed)
            withContext(Dispatchers.Main) { onDone(true) }
        }
    }

    fun renameGroup(id: Long, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { groupRepo.rename(id, trimmed) }
    }

    fun deleteGroup(id: Long) {
        viewModelScope.launch(Dispatchers.IO) { groupRepo.delete(id) }
    }
}

/** 记忆列表筛选条件组合（供 memories 流 combine 使用）。 */
private data class MemoryFilter(
    val archived: Boolean,
    val section: String,
    val group: Long?,
    val privacyOn: Boolean
)
