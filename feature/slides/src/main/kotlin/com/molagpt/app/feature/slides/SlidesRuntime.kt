package com.molagpt.app.feature.slides

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.molagpt.app.core.network.SlidesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException

/** 进程内共用的排版核心、字体与图片缓存；关闭编辑器后的最后一次保存也在这里的作用域里完成。 */
internal object SlidesRuntime {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var core: SlidesCore? = null
    private var fonts: SlidesFonts? = null

    /** 解码后的图片，按内容哈希缓存。 */
    val images = object : LruCache<String, Bitmap>(48 shl 20) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    @Synchronized
    fun core(context: Context): SlidesCore = core ?: SlidesCore(context.applicationContext).also { core = it }

    @Synchronized
    fun fonts(context: Context, api: SlidesApi): SlidesFonts =
        fonts ?: SlidesFonts(context.applicationContext, api).also { fonts = it }
}

/** 预热排版核心：点开演示文稿卡片时调用，打开编辑器时少等一次脚本载入。 */
fun prepareSlidesEditor(context: Context) {
    val core = SlidesRuntime.core(context)
    SlidesRuntime.scope.launch { runCatching { core.warm() } }
}

/**
 * 把页面画成位图：核心生成 SVG，[SlideSvgRenderer] 绘制。图片先读本机缓存，没有时向云端读取并按哈希校验。
 */
internal class SlidesPainter(
    private val id: String,
    private val core: SlidesCore,
    private val fonts: SlidesFonts,
    private val draft: SlidesDraft,
    private val api: SlidesApi,
) {
    private val loads = HashMap<String, Deferred<Unit>>()
    private val rendering = Semaphore(2)
    /** 有图片读不到时调用，由界面提示。 */
    var onMissingImage: () -> Unit = {}

    /**
     * [deck] 提供尺寸、主题与素材表；[revision] 是读取缺失图片时使用的版本（版本记录预览时为该版本）。
     */
    data class RenderedPage(val bitmap: Bitmap, val complete: Boolean)

    suspend fun render(deck: JsonObject, slide: JsonObject, widthPx: Int, revision: Int): RenderedPage {
        val images = HashMap<String, Bitmap?>()
        for ((assetId, hash) in slideAssetHashes(deck, slide)) {
            images[assetId] = hash?.let { image(it, revision) }
        }
        val svg = core.svg(layoutOf(deck), slide.toString())
        val families = FAMILY.findAll(svg).flatMap { m -> m.groupValues[1].split(',').map { it.trim().trim('\'', '"') } }
            .filter(fonts::knows).toSet()
        if (families.isNotEmpty()) SlidesRuntime.scope.launch { fonts.ensure(families) }
        return rendering.withPermit {
            val bitmap = withContext(Dispatchers.Default) { SlideSvgRenderer(fonts) { images[it] }.render(svg, widthPx) }
            RenderedPage(bitmap, images.values.none { it == null })
        }
    }

    private suspend fun image(sha: String, revision: Int): Bitmap? {
        SlidesRuntime.images.get(sha)?.let { return it }
        val file = draft.assetFile(sha)
        if (!file.isFile) {
            val pending = loads[sha] ?: SlidesRuntime.scope.async {
                draft.cacheAsset(sha, api.asset(id, sha, revision))
            }.also { loads[sha] = it }
            try {
                pending.await()
            } catch (error: IOException) {
                onMissingImage()
                return null
            } finally {
                if (loads[sha] === pending) loads.remove(sha)
            }
        }
        val bitmap = withContext(Dispatchers.IO) { decode(file) } ?: return null
        SlidesRuntime.images.put(sha, bitmap)
        return bitmap
    }

    private fun decode(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_IMAGE_SIDE) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private companion object {
        const val MAX_IMAGE_SIDE = 2560
        val FAMILY = Regex("""font-family="([^"]+)"""")
    }
}

internal fun slideAssetHashes(deck: JsonObject, slide: JsonObject): Map<String, String?> {
    val assets = deck.assets.associate { it.id to it.obj?.get("sha256").str }
    return usedAssets(slide).associateWith { assets[it] }
}

/** 不含备注的页面内容，备注改动不触发重画。 */
internal fun JsonElement.visual(): JsonObject = (this as JsonObject).without("notes")
