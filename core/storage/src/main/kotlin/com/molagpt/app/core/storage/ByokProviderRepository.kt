package com.molagpt.app.core.storage

import com.molagpt.app.core.common.DispatcherProvider
import com.molagpt.app.core.common.Logger
import com.molagpt.app.core.model.ByokProvider
import com.molagpt.app.core.model.ByokProviderPresets
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.core.storage.dao.ByokProviderDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import com.molagpt.app.core.storage.entity.ByokProviderEntity

class ByokProviderRepository(
    private val dao: ByokProviderDao,
    private val credentialStore: CredentialStore,
    private val dispatchers: DispatcherProvider,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.io),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val gate = Mutex()
    private val _snapshot = MutableStateFlow<List<ByokProvider>?>(null)

    /** 最近一次解码完成的内存快照；首次加载完成前为 null。 */
    val currentProviders: List<ByokProvider>? get() = _snapshot.value

    /** 进程内共享的 BYOK 提供商流：单次 Room 订阅与解码供多页面复用，避免切换页面重复查库与解密。 */
    val providers: Flow<List<ByokProvider>> = dao.observeAll()
        .conflate()
        .map { list() }
        .onEach { _snapshot.value = it }
        .catch { error ->
            Logger.w("ByokProviders", "读取 BYOK 服务列表失败: ${error.message}", error)
            val fallback = _snapshot.value ?: emptyList()
            _snapshot.value = fallback
            emit(fallback)
        }
        .shareIn(scope, SharingStarted.Lazily, replay = 1)

    suspend fun list(): List<ByokProvider> = withContext(dispatchers.io) {
        gate.withLock {
            dao.list().map(::decode).also { _snapshot.value = it }
        }
    }

    suspend fun get(id: String): ByokProvider? = withContext(dispatchers.io) {
        gate.withLock { dao.get(id)?.let(::decode) }
    }

    suspend fun upsert(provider: ByokProvider, preserveModels: Boolean = false) = withContext(dispatchers.io) {
        gate.withLock {
            val row = dao.get(provider.id)
            val next = if (preserveModels && row != null) provider.copy(models = decode(row).models) else provider
            save(row, next)
        }
    }

    suspend fun update(id: String, transform: (ByokProvider) -> ByokProvider): Boolean = withContext(dispatchers.io) {
        gate.withLock {
            val row = dao.get(id) ?: return@withLock false
            val current = decode(row)
            val updated = transform(current)
            require(updated.id == id)
            if (updated == current) return@withLock false
            save(row, updated)
            true
        }
    }

    suspend fun delete(id: String) = withContext(dispatchers.io) {
        gate.withLock {
            val row = dao.get(id) ?: return@withLock
            withContext(NonCancellable) {
                dao.delete(id)
                deleteKey(secretKey(row))
                deleteKey(legacyKey(id))
            }
        }
    }

    private fun decode(row: ByokProviderEntity): ByokProvider {
        val encoded = credentialStore.loadSecret(secretKey(row))
        val key = if (encoded == null) credentialStore.loadSecret(legacyKey(row.id))
            else encoded.removePrefix("key:").takeIf { encoded.startsWith("key:") }
        return row.toDomain(json, key)
    }

    private suspend fun save(old: ByokProviderEntity?, provider: ByokProvider) {
        val normalized = provider.normalized()
        val oldKey = old?.let(::decode)?.apiKey
        val key = normalized.apiKey?.takeIf { it.isNotBlank() }
        val sortOrder = old?.sortOrder ?: dao.list().size
        val row = normalized.toEntity(json, sortOrder)
        if (old != null && oldKey == key) {
            dao.upsert(row.copy(updatedAt = old.updatedAt))
            return
        }
        // The encrypted value for the next revision is staged before Room points to it.
        // Readers can only see the old pair or the new pair, even if the process dies in between.
        val staged = if (old == null) row else row.copy(updatedAt = maxOf(row.updatedAt, old.updatedAt + 1))
        withContext(NonCancellable) {
            credentialStore.saveSecret(secretKey(staged), key?.let { "key:$it" } ?: "none", synchronous = true)
            dao.upsert(staged)
            if (old != null) deleteKey(secretKey(old))
            deleteKey(legacyKey(staged.id))
        }
    }

    private fun deleteKey(slot: String) {
        try {
            credentialStore.saveSecret(slot, null, synchronous = true)
        } catch (error: IllegalStateException) {
            Logger.w("ByokProviders", "清理已失效的安全凭据失败", error)
        }
    }

    fun preset(id: String): ByokProvider? =
        ByokProviderPresets.defaults.firstOrNull { it.id == id }

    private fun ByokProvider.normalized(): ByokProvider = copy(
        baseUrl = baseUrl.trim(),
        chatPath = chatPath.trim().trimStart('/'),
        modelsPath = modelsPath.trim().trimStart('/'),
        imagePath = imagePath.trim().trimStart('/'),
        imageEditPath = imageEditPath.trim().trimStart('/'),
        models = models.map {
            it.copy(providerId = id, providerName = name, providerKind = ProviderKind.BYOK)
        },
    )

    private fun legacyKey(id: String): String = "byok.provider.api_key:$id"
    private fun secretKey(row: ByokProviderEntity): String = "byok.provider.slot:" + row.id + ":" + row.updatedAt
}

fun ByokProvider.allModels(): List<ProviderModel> =
    models.map { it.copy(providerId = id, providerName = name, providerKind = ProviderKind.BYOK) }
