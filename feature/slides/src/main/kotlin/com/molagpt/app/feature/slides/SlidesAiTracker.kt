package com.molagpt.app.feature.slides

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/**
 * 「让 MolaGPT 修改」：把要求发到原对话，并按网页编辑器的方式跟踪这次回复的运行日志
 * （stream_runs.php，用核心的 RunLog 解析），日志里出现新版本时立即拉取。修改期间文稿只读。
 */
@Stable
internal class SlidesAiTracker(private val model: SlidesEditorModel) {
    enum class Outcome { Running, Updated, Unchanged, Unconfirmed, Resumed, Failed }

    @Stable
    class Activity {
        val started = System.currentTimeMillis()
        var log by mutableStateOf<JsonObject?>(null)
        var outcome by mutableStateOf(Outcome.Running)
        var error by mutableStateOf<String?>(null)
        val title get() = when (outcome) {
            Outcome.Running -> "MolaGPT 正在修改"
            Outcome.Updated -> "修改已完成"
            Outcome.Unchanged -> "回复已结束，文稿未变"
            Outcome.Unconfirmed -> "回复已结束"
            Outcome.Resumed -> "已恢复编辑"
            Outcome.Failed -> "修改未完成"
        }
    }

    var activity by mutableStateOf<Activity?>(null); private set
    var run by mutableStateOf<String?>(null); private set
    val running get() = run != null

    /** 由宿主提供：在原对话发起修改并返回回复的 Run ID；查询 stream_runs.php。 */
    var startEdit: suspend (conversationId: String, text: String) -> String = { _, _ -> error("当前无法发起修改") }
    var queryRuns: suspend (JsonObject) -> JsonObject = { error("当前无法查询修改进度") }

    private var job: Job? = null
    private var failure = CompletableDeferred<String?>()

    /** [scope] 为 elements、slide 或 deck；发给对话的文字与网页版一致。 */
    suspend fun send(scope: String, request: String, elementIds: List<String>, pageId: String) {
        val doc = model.doc
        if (doc.conversationDeleted || doc.conversation.isNullOrBlank()) throw IllegalStateException("原对话已删除")
        model.ensureSynced()
        val page = model.pages.indexOfFirst { it.id == pageId }
        if (scope != "deck" && page < 0) throw IllegalStateException("该页面已删除，请重新选择修改范围")
        val title = model.deck["title"].str?.takeIf { it.isNotEmpty() } ?: "未命名演示文稿"
        val where = if (scope == "deck") "" else "第 ${page + 1} 页（页面 ID $pageId）"
        val elements = if (scope == "elements") "的选中元素（元素 ID ${elementIds.joinToString("、")}）" else ""
        val runId = startEdit(doc.conversation!!, "修改演示文稿「$title」（文稿 ID ${model.id}）$where$elements：$request")
        track(runId)
    }

    /** 宿主得知这次回复已明确失败（服务端未建立运行记录）。 */
    fun fail(runId: String, message: String) {
        if (runId == run) failure.complete(message)
    }

    /** 「恢复编辑」：不再等待这次回复，之后的新版本仍会经对话送达。 */
    fun stop() {
        if (!running) return
        activity?.outcome = Outcome.Resumed
        job?.cancel()
        run = null
        model.doc.locked = false
    }

    fun dismiss() {
        if (!running) activity = null
    }

    private fun track(runId: String) {
        failure = CompletableDeferred()
        val current = Activity()
        run = runId
        activity = current
        model.doc.locked = true
        model.select(emptyList())
        val baseRevision = model.doc.revision
        job = model.scope.launch {
            try {
                follow(runId, current)
                val reportedRevision = current.log?.get("revisions").obj?.get(model.id)?.num()?.toInt() ?: 0
                val refreshed = withTimeoutOrNull(8_000) { model.doc.pull() } == true
                current.outcome = when {
                    reportedRevision > baseRevision && model.doc.revision >= reportedRevision -> Outcome.Updated
                    refreshed && model.doc.revision == baseRevision -> Outcome.Unchanged
                    else -> Outcome.Unconfirmed
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                current.outcome = Outcome.Failed
                current.error = error.message ?: "修改未完成，请在原对话查看"
            } finally {
                if (run == runId) {
                    run = null
                    model.doc.locked = false
                }
                withContext(NonCancellable) { runCatching { model.core.runLogDrop(runId) } }
            }
        }
    }

    private suspend fun follow(runId: String, activity: Activity) {
        val start = System.currentTimeMillis()
        var cursor = 0L
        var seen = false
        while (true) {
            if (!model.accountValid()) throw IllegalStateException("登录账户已更改")
            val result = queryRuns(jsonOf("action" to "log", "run_id" to runId, "from" to cursor))
            val status = result["status"].num().toInt()
            val body = result["body"].obj
            when {
                status == 404 && !seen && System.currentTimeMillis() - start < 60_000 ->
                    if (failure.isCompleted) failure.await()?.let { throw IllegalStateException(it) }
                // 隐私模式的回复结束后日志即被删除。
                status == 404 && seen -> return
                status != 200 || body == null -> throw IllegalStateException(result["message"].str ?: "无法读取修改过程，请在原对话查看")
                else -> {
                    seen = true
                    val runStatus = body["status"].str
                    cursor = body["cursor"].num(cursor.toDouble()).toLong()
                    val data = body["data"].str
                    if (!data.isNullOrEmpty()) {
                        val log = model.core.runLogFeed(runId, data)
                        activity.log = log
                        val revision = log["revisions"].obj?.get(model.id)?.num()?.toInt()
                        if (revision != null && revision > model.doc.revision) model.doc.pull(revision)
                    }
                    if (runStatus == "error" || runStatus == "lost" || runStatus == "stopped") {
                        throw IllegalStateException((if (failure.isCompleted) failure.await() else null) ?: "修改未完成，请在原对话查看")
                    }
                    if (runStatus != "streaming") return
                }
            }
            if (!seen && !failure.isCompleted) withTimeoutOrNull(1_500) { failure.await() } else delay(1_500)
        }
    }
}
