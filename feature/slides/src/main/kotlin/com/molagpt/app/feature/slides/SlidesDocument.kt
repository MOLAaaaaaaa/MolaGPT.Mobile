package com.molagpt.app.feature.slides

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.molagpt.app.core.model.SlidesPresentationSummary
import com.molagpt.app.core.network.MolaAuthExpiredException
import com.molagpt.app.core.network.SlidesApi
import com.molagpt.app.core.network.SlidesHttpException
import com.molagpt.app.core.network.SlidesRevisionConflictException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException

internal enum class SyncState { Loading, Saved, Pending, Saving, Offline, Failed, ReadOnly }

/**
 * 一份演示文稿在本机的状态：工作稿所依据的云端版本、工作稿，以及两者之间的保存循环（照 Desktop 的 SlidesDocument）。
 * 未保存的修改一直留在本机，直到云端接受。云端有更新的版本（模型、网页或其他设备保存）时，
 * 用网页编辑器的三方合并把本机修改重放到最新版本上再保存，两边都不丢。所有方法都在主线程调用。
 */
internal class SlidesDocument(
    val id: String,
    private val api: SlidesApi,
    private val core: SlidesCore,
    val draft: SlidesDraft,
    private val scope: CoroutineScope,
    private val accountValid: () -> Boolean,
    private val publish: (SlidesPresentationSummary) -> Unit,
) {
    var state by mutableStateOf(SyncState.Loading); private set
    var problem by mutableStateOf<String?>(null); private set
    /** 工作稿；只经由本类修改。 */
    var deck by mutableStateOf(draft.deck); private set
    /** 模型修改本文稿期间为 true，本机保存等它结束。 */
    var locked by mutableStateOf(false)
    var canEdit by mutableStateOf(false); private set
    /** 工作稿所依据的云端版本，0 表示尚未读到。 */
    var revision by mutableIntStateOf(0); private set

    /** 内容被本机编辑以外的来源替换：云端版本，或合并到云端版本上的本机修改。 */
    var onReplaced: (changedSlides: Set<String>, merged: Boolean, saveReconciled: Boolean) -> Unit = { _, _, _ -> }

    private val gate = draft.cloudGate
    var refreshGeneration by mutableIntStateOf(0); private set
    private var saveJob: Job? = null
    private var persistJob: Job? = null
    private var failures = 0
    private var opened = false
    private var closed = false

    val loaded get() = revision > 0
    val dirty get() = draft.dirty
    val conversation get() = draft.conversation
    val conversationDeleted get() = draft.conversationDeleted

    /** 先显示本机副本，再与云端同步。 */
    suspend fun open() {
        val hasDraft = draft.read()
        if (closed || !draft.ownsDraft) return
        opened = true
        if (hasDraft) {
            syncFields()
            onReplaced(deck.slides.map { it.id }.toSet(), false, false)
            updateState()
        }
        sync()
    }

    private suspend fun sync() {
        pull()
        if (dirty) save()
    }

    /** 云端可能比 [atLeast] 新时拉取。 */
    suspend fun pull(atLeast: Int? = null): Boolean = gate.withLock {
        if (!opened || !draft.ownsDraft || closed) return@withLock false
        try {
            if (atLeast != null && atLeast <= draft.revision) return@withLock true
            pullCore()
            refreshGeneration++
            problem = null
            updateState()
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            handle(error)
            false
        }
    }

    /** 本机编辑后的工作稿；撤销、重做也经由这里。 */
    fun update(next: JsonObject) {
        if (!loaded) return
        setWorking(pruneAssets(next))
        persistJob?.cancel()
        persistJob = scope.launch { delay(PERSIST_DELAY); persist() }
        scheduleSave(SAVE_DELAY)
        updateState()
    }

    /** 立即保存；云端没有完全收下工作稿时抛出原因。 */
    suspend fun flush() {
        saveJob?.cancel()
        persistJob?.cancel()
        persist()
        save(flush = true)
        if (!loaded || dirty) throw IllegalStateException(problem ?: if (!canEdit) "当前文稿只读，本机修改已保留" else "本机修改尚未同步")
    }

    /** 允许界面退出前先确认本机已落盘，无需等网络。 */
    suspend fun prepareClose(): Boolean {
        if (!persist()) return false
        closed = true
        saveJob?.cancel()
        persistJob?.cancel()
        return true
    }

    suspend fun finishClose() {
        if (draft.ownsDraft && dirty && canEdit && !locked && accountValid()) {
            withTimeoutOrNull(120_000) { save(flush = true) }
        }
    }

    /** 失败后的重试先拉取云端，普通保存直接提交差异。 */
    private fun scheduleSave(delayMs: Long, retry: Boolean = false) {
        saveJob?.cancel()
        if (closed) return
        // 等待可以被新的修改打断，已经开始的保存不能：请求可能已到云端。
        saveJob = scope.launch {
            delay(delayMs)
            scope.launch { if (retry) sync() else save() }
        }
    }

    private suspend fun save(flush: Boolean = false) {
        gate.withLock {
            if (!draft.ownsDraft) return
            try {
                var attempt = 0
                while (loaded && dirty && canEdit && !locked) {
                    // 每次冲突说明期间有人保存过，继续合并，但不无限重试。
                    if (attempt++ == 4) throw SlidesHttpException(409, "云端版本一直在变化，稍后会重试")
                    checkAccount()
                    state = SyncState.Saving
                    val snapshot = uploadAssets(draft.deck)
                    val ops = core.diff(draft.base, snapshot)
                    checkAccount()
                    try {
                        val saved = if (ops.isEmpty()) null else api.save(id, draft.revision, ops)
                        checkAccount()
                        adoptRegisteredAssets(snapshot)
                        val canonical = saved?.deck ?: snapshot
                        val revision = saved?.revision ?: draft.revision
                        if (canonical != snapshot) {
                            while (true) {
                                val local = draft.deck
                                val pending = core.diff(snapshot, local)
                                val working = if (pending.isEmpty()) canonical else core.replay(canonical, pending, snapshot)
                                checkAccount()
                                if (draft.deck !== local) continue
                                draft.accept(canonical, revision, false)
                                setWorking(working)
                                syncFields()
                                onReplaced(changedSlides(local, working), pending.isNotEmpty(), true)
                                break
                            }
                        } else {
                            draft.accept(canonical, revision, false)
                        }
                        syncFields()
                        persist()
                        if (draft.ownsDraft) publishSummary()
                        if (!flush) break
                    } catch (conflict: SlidesRevisionConflictException) {
                        pullCore()
                    }
                }
                failures = 0
                problem = null
                updateState()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                handle(error)
            }
        }
    }

    private suspend fun pullCore() {
        checkAccount()
        val cloud = api.get(id)
        checkAccount()
        val latest = cloud["deck"].obj ?: throw IOException("服务器没有返回文稿数据")
        val revision = cloud["revision"].num().toInt()
        val presentation = cloud["presentation"].obj
        draft.canEdit = cloud["can_edit"].bool ?: false
        draft.conversation = presentation?.get("conversation_id").str ?: draft.conversation
        draft.conversationDeleted = presentation?.get("conversation_deleted").bool ?: false
        syncFields()
        if (revision != draft.revision || latest != draft.base) {
            val before = draft.deck
            val merged = dirty
            if (merged) {
                while (true) {
                    val local = draft.deck
                    val ops = core.diff(draft.base, local)
                    val working = core.replay(latest, ops, draft.base)
                    checkAccount()
                    // 计算期间又有本机修改时重来，免得覆盖它。
                    if (draft.deck !== local) continue
                    draft.accept(latest, revision, false)
                    setWorking(working)
                    syncFields()
                    break
                }
            } else {
                draft.accept(latest, revision, true)
                setWorking(latest)
                syncFields()
            }
            persist()
            onReplaced(changedSlides(before, draft.deck), merged, false)
        } else {
            persist()
        }
        if (draft.ownsDraft) publishSummary()
    }

    /** 本机新加的图片在第一次引用它的保存之前上传。 */
    private suspend fun uploadAssets(snapshot: JsonObject): JsonObject {
        val known = draft.base.assets.map { it.id }.toSet()
        val used = usedAssets(snapshot.slides)
        val result = ArrayList<JsonElement>()
        for (asset in snapshot.assets) {
            val assetId = asset.id
            if (assetId in known) { result.add(asset); continue }
            if (assetId !in used) continue
            val sha = asset.obj!!["sha256"].str!!
            var remote = draft.uploaded(sha)
            if (remote == null) {
                val bytes = withContext(Dispatchers.IO) { draft.assetFile(sha).readBytes() }
                checkAccount()
                remote = api.upload(id, bytes, asset.obj!!["mime"].str ?: "image/png")
                checkAccount()
                if (remote["sha256"].str != sha) throw IOException("云端图片与本机图片不一致")
                draft.rememberUpload(sha, remote)
            }
            result.add(jsonOf(
                "id" to assetId, "sha256" to sha, "mime" to remote["mime"].str,
                "width" to remote["width"].num().toInt(), "height" to remote["height"].num().toInt(),
            ))
        }
        return if (result == snapshot.assets) snapshot else snapshot.with("assets", JsonArray(result))
    }

    /** 上传期间的编辑留在工作稿里，只接过登记后的图片条目。 */
    private fun adoptRegisteredAssets(snapshot: JsonObject) {
        val registered = snapshot.assets.associateBy { it.id }
        val working = draft.deck.assets
        val adopted = working.map { asset ->
            val match = registered[asset.id]
            if (match != null && match != asset && match.obj!!["sha256"] == asset.obj!!["sha256"]) match else asset
        }
        if (adopted != working.toList()) setWorking(draft.deck.with("assets", JsonArray(adopted)))
    }

    /** 保留页面用到的图片，以及基准版本登记过的全部图片：撤销与恢复版本可能把引用它们的页面带回来。 */
    private fun pruneAssets(next: JsonObject): JsonObject {
        val keep = usedAssets(next.slides).toMutableSet()
        val assets = next.assets.toMutableList()
        val present = assets.map { it.id }.toMutableSet()
        for (asset in draft.base.assets) {
            keep += asset.id
            if (present.add(asset.id)) assets.add(asset)
        }
        val pruned = assets.filter { it.id in keep }
        return if (pruned == next.assets.toList()) next else next.with("assets", JsonArray(pruned))
    }

    private suspend fun persist(): Boolean {
        if (!loaded) return true
        return try {
            draft.write()
        } catch (error: IOException) {
            problem = "本机草稿保存失败：" + error.message
            state = SyncState.Failed
            false
        }
    }

    /** 记录失败原因；临时性的按退避重试。 */
    private fun handle(error: Exception) {
        if (closed) return
        val status = (error as? SlidesHttpException)?.status
        when {
            error is MolaAuthExpiredException || status == 401 -> {
                problem = "登录状态已失效，请重新登录"
                state = SyncState.Failed
            }
            status == 403 -> {
                draft.canEdit = false
                syncFields()
                scope.launch { persist() }
                problem = error.message
                state = SyncState.ReadOnly
            }
            status == 404 -> {
                problem = "该演示文稿已删除，或不属于当前账户"
                state = SyncState.Failed
            }
            error is SlidesHttpException && (status == null || status == 409 || status == 429 || status >= 500) -> {
                problem = if (status == null) (if (dirty) "无法连接 MolaGPT，修改已保存在本机" else "无法连接 MolaGPT") else error.message
                state = SyncState.Offline
                scheduleSave(RETRY_DELAYS[minOf(failures++, RETRY_DELAYS.size - 1)], retry = true)
            }
            error is IOException || error is IllegalStateException || error is IllegalArgumentException -> {
                problem = error.message
                state = SyncState.Failed
            }
            else -> throw error
        }
    }

    private fun updateState() {
        state = when {
            !loaded -> SyncState.Loading
            !canEdit -> SyncState.ReadOnly
            dirty -> SyncState.Pending
            else -> SyncState.Saved
        }
    }

    private fun setWorking(next: JsonObject) {
        draft.setWorking(next)
        deck = next
    }

    private fun syncFields() {
        canEdit = draft.canEdit
        deck = draft.deck
        revision = draft.revision
    }

    private fun publishSummary() = publish(SlidesPresentationSummary(
        id = id,
        title = draft.base["title"].str,
        slideCount = draft.base.slides.size,
        revision = draft.revision,
        conversationId = draft.conversation,
    ))

    private fun checkAccount() {
        if (!draft.ownsDraft) throw CancellationException("编辑器已重新打开")
        if (!accountValid()) throw IllegalStateException("登录账户已更改")
    }

    private companion object {
        const val SAVE_DELAY = 1_200L
        const val PERSIST_DELAY = 300L
        val RETRY_DELAYS = longArrayOf(5_000, 15_000, 45_000, 120_000)

        fun changedSlides(before: JsonObject, after: JsonObject): Set<String> {
            val old = before.slides.associateBy { it.id }
            return after.slides.filter { old[it.id] != it }.map { it.id }.toSet()
        }
    }
}
