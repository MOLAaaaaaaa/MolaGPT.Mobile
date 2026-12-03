package com.molagpt.app.feature.slides

import android.system.ErrnoException
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.security.MessageDigest

/** 本机的一份工作稿（按账户隔离）。[revision] 永远描述 [base]，不含未保存的修改。 */
internal class SlidesDraft(root: File, account: String, val id: String) {
    private val folder = File(File(root, sha256(account.toByteArray())), id)
    private val access = accessFor(folder)
    private val owner = Any()
    val cloudGate get() = access.cloud
    val ownsDraft get() = access.owner === owner
    private var receipts = JsonObject(emptyMap())

    var base = JsonObject(emptyMap()); private set
    var deck = JsonObject(emptyMap()); private set
    var revision = 0; private set
    var canEdit = false
    var conversationDeleted = false
    var conversation: String? = null
    val dirty get() = revision > 0 && base != deck

    init {
        require(com.molagpt.app.core.network.ServerToolApi.isPresentationId(id)) { "无效的演示文稿" }
    }

    suspend fun read(): Boolean = access.disk.withLock {
        // An earlier editor may still be saving to the cloud. Its local writes end at this handoff.
        access.owner = owner
        val state = withContext(Dispatchers.IO) {
            val file = File(folder, "draft.json")
            runCatching { parseObject(file.readText()) }.getOrNull()
        } ?: return@withLock false
        base = state["base"].obj ?: return@withLock false
        deck = state["deck"].obj ?: return@withLock false
        revision = state["revision"].num().toInt()
        conversation = state["conversation"].str
        canEdit = state["canEdit"].bool ?: false
        conversationDeleted = state["conversationDeleted"].bool ?: false
        receipts = state["uploads"].obj ?: JsonObject(emptyMap())
        true
    }

    /** 当前状态的快照文本，在主线程取，写盘放到 IO。 */
    fun snapshot(): String = jsonOf(
        "base" to base, "deck" to deck, "revision" to revision, "conversation" to conversation,
        "canEdit" to canEdit, "conversationDeleted" to conversationDeleted, "uploads" to receipts,
    ).toString()

    suspend fun write(): Boolean = access.disk.withLock {
        if (!ownsDraft) return@withLock false
        val snapshot = snapshot()
        withContext(Dispatchers.IO) {
            folder.mkdirs()
            val file = File(folder, "draft.json")
            val temp = File(folder, "draft.json.tmp")
            try {
                temp.outputStream().use { output ->
                    output.write(snapshot.toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }
                Os.rename(temp.path, file.path)
            } catch (error: ErrnoException) {
                throw IOException("无法替换本机草稿", error)
            } finally {
                temp.delete()
            }
        }
        true
    }

    fun accept(deck: JsonObject, revision: Int, replaceWorking: Boolean) {
        base = deck
        this.revision = revision
        if (replaceWorking) this.deck = deck
    }

    fun setWorking(deck: JsonObject) {
        this.deck = deck
    }

    fun assetFile(hash: String): File {
        if (hash.length != 64 || !hash.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) throw IOException("图片标识无效")
        return File(File(folder, "assets"), hash.lowercase())
    }

    suspend fun cacheAsset(hash: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        if (sha256(bytes) != hash.lowercase()) throw IOException("图片校验失败")
        val dest = assetFile(hash)
        if (dest.isFile) return@withContext
        dest.parentFile?.mkdirs()
        val temp = File(dest.parentFile, dest.name + "." + System.nanoTime() + ".tmp")
        try {
            temp.writeBytes(bytes)
            if (!temp.renameTo(dest) && !dest.isFile) throw IOException("无法保存图片")
        } finally {
            temp.delete()
        }
    }

    fun uploaded(hash: String): JsonObject? = receipts[hash].obj

    suspend fun rememberUpload(hash: String, asset: JsonObject) {
        receipts = receipts.with(hash, asset)
        write()
    }

    private class Access {
        val disk = Mutex()
        val cloud = Mutex()
        var owner: Any? = null
    }

    companion object {
        private val active = HashMap<File, WeakReference<Access>>()

        @Synchronized
        private fun accessFor(folder: File): Access {
            active[folder]?.get()?.let { return it }
            active.entries.removeAll { it.value.get() == null }
            return Access().also { active[folder] = WeakReference(it) }
        }

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
