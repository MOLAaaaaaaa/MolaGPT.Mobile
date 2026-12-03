package com.molagpt.app.feature.slides

import android.content.Context
import android.graphics.Typeface
import com.molagpt.app.core.network.SlidesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 排版测量所用的字体，与 Desktop 同一套静态 TTF（站点 /v2/fonts/slides-desktop/<版本>/），
 * 某个字体族第一次用到时下载，按清单校验大小与 SHA-256。下载完成前页面用系统字体显示。
 */
internal class SlidesFonts(context: Context, private val api: SlidesApi) {
    data class Face(val family: String, val bold: Boolean, val file: String, val bytes: Long, val sha256: String)
    data class Progress(val done: Long, val total: Long)

    private val root = File(context.filesDir, "slides-fonts")
    private val version: String
    private val faces: List<Face>
    private val typefaces = ConcurrentHashMap<String, Typeface>()
    private val mutex = Mutex()

    private val _progress = MutableStateFlow<Progress?>(null)
    /** 下载中的进度；没有下载时为 null。 */
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private val _generation = MutableStateFlow(0)
    /** 每下载完一批字体加一，页面缓存以此判断是否需要重画。 */
    val generation: StateFlow<Int> = _generation.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        val manifest = context.assets.open("slides/slides-fonts.json").use { parseObject(it.readBytes().toString(Charsets.UTF_8)) }
        version = manifest["version"].str!!
        faces = manifest["files"].arr!!.map {
            val f = it.obj!!
            Face(f["family"].str!!, f["bold"].bool!!, f["file"].str!!, f["bytes"].num().toLong(), f["sha256"].str!!)
        }
    }

    private val folder get() = File(root, version)

    fun knows(family: String) = faces.any { it.family == family }

    /** 已下载的字体文件；未下载时为 null。 */
    fun file(family: String, bold: Boolean): File? =
        faces.firstOrNull { it.family == family && it.bold == bold }?.let { File(folder, it.file) }?.takeIf { it.isFile }

    /** 已下载的字体，供文字编辑页加载。 */
    fun available(): List<Pair<Face, File>> = faces.map { it to File(folder, it.file) }.filter { it.second.isFile }

    /**
     * 文稿字体；未下载时用相近的系统字体代替。返回的字形是否为粗体由 [bold] 决定：
     * 文稿字体包里有粗体文件，系统字体则用合成粗体。
     */
    fun typeface(family: String, bold: Boolean): Typeface {
        val key = "$family|$bold"
        typefaces[key]?.let { return it }
        val file = file(family, bold)
        val face = if (file != null) {
            runCatching { Typeface.createFromFile(file) }.getOrNull()
        } else null
        val resolved = face ?: Typeface.create(fallback(family), if (bold) Typeface.BOLD else Typeface.NORMAL)
        // 系统字体只是临时替身，下载完成后要换成文稿字体，所以不缓存。
        if (face != null) typefaces[key] = resolved
        return resolved
    }

    private fun fallback(family: String): Typeface = when {
        family.contains("Serif") -> Typeface.SERIF
        else -> Typeface.SANS_SERIF
    }

    /** 下载列出的字体族中尚未下载的粗细两档；失败时记录原因，不抛出。 */
    suspend fun ensure(families: Collection<String>) {
        val wanted = families.toSet()
        if (missing(wanted).isEmpty()) return
        mutex.withLock {
            val missing = missing(wanted)
            if (missing.isEmpty()) return
            try {
                download(missing)
                _error.value = null
                _generation.update { it + 1 }
            } catch (error: IOException) {
                _error.value = error.message ?: "演示文稿字体下载失败"
            } finally {
                _progress.value = null
            }
        }
    }

    private fun missing(families: Set<String>) =
        faces.filter { it.family in families && !File(folder, it.file).isFile }

    private suspend fun download(missing: List<Face>) {
        val total = missing.sumOf { it.bytes }
        var done = 0L
        _progress.value = Progress(0, total)
        withContext(Dispatchers.IO) { folder.mkdirs() }
        for (face in missing) {
            val target = File(folder, face.file)
            val temp = File(folder, face.file + ".part")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var read = 0L
                withContext(Dispatchers.IO) {
                    temp.outputStream().buffered().use { out ->
                        val sink = object : java.io.OutputStream() {
                            override fun write(b: Int) = throw UnsupportedOperationException()
                            override fun write(b: ByteArray, off: Int, len: Int) {
                                digest.update(b, off, len)
                                out.write(b, off, len)
                            }
                        }
                        api.download("$BASE_URL$version/${face.file}", face.bytes, sink) { n ->
                            read += n
                            done += n
                            _progress.value = Progress(done, total)
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                if (read != face.bytes || hash != face.sha256) throw IOException("字体文件校验失败")
                withContext(Dispatchers.IO) {
                    if (!temp.renameTo(target)) throw IOException("无法保存字体文件")
                }
            } finally {
                withContext(Dispatchers.IO) { temp.delete() }
            }
        }
        withContext(Dispatchers.IO) {
            root.listFiles()?.filter { it.name != version }?.forEach { it.deleteRecursively() }
        }
    }

    private companion object {
        const val BASE_URL = "https://chatgpt.wljay.cn/v2/fonts/slides-desktop/"
    }
}
