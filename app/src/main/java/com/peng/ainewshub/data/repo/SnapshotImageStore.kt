package com.peng.ainewshub.data.repo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import com.peng.ainewshub.data.net.HttpClients
import com.peng.ainewshub.ui.webview.cleanShareUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * 离线阅读图片本地化存储 —— 为「收藏 / 稍后读永久正文存档」与「14 天临时阅读缓存」提供离线图片缓存。
 *
 * 目录划分（按文章归一化 URL 哈希分目录，零 Room Schema 迁移，O(1) 随文章删除清理）：
 *  - 永久离线图片：`filesDir/snapshot_images/<articleSha256>/<imgSha256>.<ext>`（不随清理缓存删除）；
 *  - 临时缓存图片：`cacheDir/reader_cache_images/<articleSha256>/<imgSha256>.<ext>`（随缓存清理与 LRU 淘汰）。
 *
 * 设计要点：
 *  - 不改写 HTML 里的 `<img src>` 原始 URL，渲染时经 `WebViewClient.shouldInterceptRequest` 与
 *    `ImageLightbox` 优先命中本地文件，完整保留原链接语义（Markdown 导出 / 图片分享 / 在线刷新不受影响）；
 *  - 抓取复用 [HttpClients.base]，附带文章 `Referer` 与浏览器 UA（403/401 时无 Referer 重试一次），
 *    单篇内限 3 路并发、单张 ≤ 10 MB、单篇 ≤ 50 张 / 25 MB，大尺寸静态图转存 WebP 控制体积；
 *  - 落盘前按魔数嗅探真实图片格式，拒绝把站点 200 HTML 防爬页错存为图片。
 */
class SnapshotImageStore internal constructor(
    val permanentDir: File,
    val tempDir: File,
    private val httpClient: OkHttpClient = HttpClients.base,
    private val enableCompression: Boolean = true
) {
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 永久离线图片存储统计（文章目录数 / 图片文件数 / 总字节数）。 */
    data class StorageStats(
        val articleCount: Int = 0,
        val imageCount: Int = 0,
        val totalBytes: Long = 0L
    )

    /** 命中的本地图片文件及其 MIME 类型。 */
    data class LocalImage(
        val file: File,
        val mimeType: String
    )

    /** 统计永久离线图片目录占用。 */
    suspend fun permanentStats(): StorageStats = withContext(Dispatchers.IO) {
        computeStats(permanentDir)
    }

    /** 统计临时离线图片目录占用。 */
    suspend fun tempStats(): StorageStats = withContext(Dispatchers.IO) {
        computeStats(tempDir)
    }

    /** 判断某篇永久存档是否已有至少一张离线图片（用于按需补抓判定）。 */
    fun hasPermanentImages(articleUrl: String): Boolean {
        val dir = articleDir(permanentDir, articleUrl) ?: return false
        return dir.isDirectory && (dir.listFiles()?.any { it.isFile && !it.name.endsWith(".tmp") && it.length() > 0L } == true)
    }

    /**
     * 同步查找本地离线图片（供 `WebViewClient.shouldInterceptRequest` 后台线程与 `ImageLightbox` 直接调用）。
     * 先在永久目录按候选文章 URL 顺序查找，再查临时目录。
     */
    fun findImageFile(candidateArticleUrls: List<String>, imageUrl: String): LocalImage? {
        val imgKey = imageFileKey(imageUrl) ?: return null
        val articleKeys = LinkedHashSet<String>(candidateArticleUrls.size)
        for (raw in candidateArticleUrls) {
            val k = articleDirKey(raw)
            if (k != null) articleKeys.add(k)
        }
        if (articleKeys.isEmpty()) return null

        for (root in listOf(permanentDir, tempDir)) {
            for (articleKey in articleKeys) {
                val found = findInArticleDir(File(root, articleKey), imgKey)
                if (found != null) return found
            }
        }
        return null
    }

    /** 后台异步抓取一篇文章的全部正文图片（不阻塞主流程）。 */
    fun fetchArticleImagesAsync(
        articleUrl: String,
        html: String,
        permanent: Boolean,
        forceRefresh: Boolean = false
    ) {
        bgScope.launch {
            runCatching {
                fetchArticleImages(articleUrl, html, permanent = permanent, forceRefresh = forceRefresh)
            }
        }
    }

    /**
     * 抓取并落盘单篇文章正文中的所有外链图片。
     * @return 成功落盘（含已存在命中）的图片数量
     */
    suspend fun fetchArticleImages(
        articleUrl: String,
        html: String,
        permanent: Boolean,
        forceRefresh: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        val root = if (permanent) permanentDir else tempDir
        val dir = articleDir(root, articleUrl) ?: return@withContext 0
        val urls = extractImageUrls(html, articleUrl)
        if (urls.isEmpty()) return@withContext 0

        if (!dir.exists()) dir.mkdirs()

        // 若该文章已超过单篇总容量上限且非强刷，直接返回现有数量
        var existingBytes = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?.sumOf { it.length() } ?: 0L
        var savedCount = 0
        val pending = ArrayList<String>(urls.size)
        for (u in urls) {
            val key = imageFileKey(u) ?: continue
            val existing = findInArticleDir(dir, key)
            if (!forceRefresh && existing != null) {
                savedCount++
            } else {
                pending.add(u)
            }
        }
        if (pending.isEmpty()) {
            dir.setLastModified(System.currentTimeMillis())
            return@withContext savedCount
        }

        val sem = Semaphore(MAX_CONCURRENT_DOWNLOADS)
        val results = coroutineScope {
            pending.map { imgUrl ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        if (existingBytes >= MAX_BYTES_PER_ARTICLE) return@withPermit 0L
                        downloadAndSaveOne(dir, articleUrl, imgUrl)
                    }
                }
            }.awaitAll()
        }

        for (written in results) {
            if (written > 0L) {
                savedCount++
                existingBytes += written
            }
        }
        dir.setLastModified(System.currentTimeMillis())

        if (!permanent) {
            pruneTempCacheIfNeeded()
        }
        savedCount
    }

    /** 删除单篇永久存档对应的图片目录（取消收藏且移出稍后读时调用）。 */
    fun deletePermanentArticle(articleUrl: String) {
        val dir = articleDir(permanentDir, articleUrl) ?: return
        runCatching { dir.deleteRecursively() }
    }

    /** 删除单篇临时阅读缓存对应的图片目录。 */
    fun deleteTempArticle(articleUrl: String) {
        val dir = articleDir(tempDir, articleUrl) ?: return
        runCatching { dir.deleteRecursively() }
    }

    /** 按哈希目录名删除临时阅读缓存对应的图片目录（供 `ReaderArticleCache` 按文件名淘汰时联动调用）。 */
    fun deleteTempArticleByHash(articleHash: String) {
        if (articleHash.isBlank()) return
        runCatching { File(tempDir, articleHash).deleteRecursively() }
    }

    /** 清理所有不在 [activeCleanUrls] 中的永久离线图片目录，防止孤儿目录残留。 */
    fun prunePermanentOrphans(activeCleanUrls: Set<String>): Int {
        if (!permanentDir.isDirectory) return 0
        val activeHashes = activeCleanUrls.mapNotNull { articleDirKey(it) }.toHashSet()
        var deleted = 0
        permanentDir.listFiles()?.forEach { child ->
            if (child.name !in activeHashes) {
                if (runCatching { child.deleteRecursively() }.getOrDefault(false)) {
                    deleted++
                }
            }
        }
        return deleted
    }

    /** 临时图片目录按总字节上限（50 MB）LRU 淘汰最旧文章目录。 */
    fun pruneTempCacheIfNeeded() {
        if (!tempDir.isDirectory) return
        val dirs = tempDir.listFiles()?.filter { it.isDirectory } ?: return
        val sized = dirs.map { d ->
            val bytes = d.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
            Triple(d, d.lastModified(), bytes)
        }
        var total = sized.sumOf { it.third }
        if (total <= MAX_TEMP_CACHE_BYTES) return
        for ((dir, _, bytes) in sized.sortedBy { it.second }) {
            if (total <= MAX_TEMP_CACHE_BYTES) break
            if (runCatching { dir.deleteRecursively() }.getOrDefault(false)) {
                total -= bytes
            }
        }
    }

    private fun downloadAndSaveOne(dir: File, refererUrl: String, imageUrl: String): Long {
        val key = imageFileKey(imageUrl) ?: return 0L
        val downloaded = fetchImageBytes(imageUrl, refererUrl)
            ?: fetchImageBytes(imageUrl, null)
            ?: return 0L

        val (rawBytes, contentType) = downloaded
        val detectedExt = detectImageExtension(rawBytes, contentType, imageUrl) ?: return 0L

        val finalPair: Pair<ByteArray, String> = if (
            enableCompression &&
            detectedExt != "gif" &&
            detectedExt != "svg" &&
            rawBytes.size > COMPRESS_THRESHOLD_BYTES
        ) {
            compressToWebpIfSmaller(rawBytes) ?: (rawBytes to detectedExt)
        } else {
            rawBytes to detectedExt
        }

        val (finalBytes, finalExt) = finalPair
        if (finalBytes.isEmpty()) return 0L

        // 清理该 key 可能遗留的旧扩展名文件，避免同 key 多文件
        for (ext in KNOWN_EXTENSIONS) {
            if (ext != finalExt) {
                runCatching { File(dir, "$key.$ext").delete() }
            }
        }

        val target = File(dir, "$key.$finalExt")
        val tmp = File(dir, "$key.$finalExt.tmp")
        return runCatching {
            tmp.writeBytes(finalBytes)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            finalBytes.size.toLong()
        }.getOrElse {
            runCatching { tmp.delete() }
            0L
        }
    }

    private fun fetchImageBytes(imageUrl: String, refererUrl: String?): Pair<ByteArray, String?>? {
        val reqBuilder = Request.Builder()
            .url(imageUrl)
            .header("User-Agent", HttpClients.DEFAULT_BROWSER_UA)
            .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
        if (!refererUrl.isNullOrBlank() &&
            (refererUrl.startsWith("http://", ignoreCase = true) ||
                refererUrl.startsWith("https://", ignoreCase = true))
        ) {
            reqBuilder.header("Referer", refererUrl)
        }
        return runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                val declaredLen = body.contentLength()
                if (declaredLen > MAX_SINGLE_IMAGE_BYTES) return@use null
                val contentType = resp.header("Content-Type")
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_SINGLE_IMAGE_BYTES) return@use null
                        out.write(buf, 0, read)
                    }
                }
                if (total == 0) null else (out.toByteArray() to contentType)
            }
        }.getOrNull()
    }

    private fun compressToWebpIfSmaller(rawBytes: ByteArray): Pair<ByteArray, String>? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return@runCatching null

        var sampleSize = 1
        while (width / (sampleSize * 2) >= MAX_IMAGE_WIDTH_PX) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: return@runCatching null
        val scaled = if (decoded.width > MAX_IMAGE_WIDTH_PX) {
            val targetHeight = (decoded.height.toLong() * MAX_IMAGE_WIDTH_PX / decoded.width)
                .toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, MAX_IMAGE_WIDTH_PX, targetHeight, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }
        try {
            val out = ByteArrayOutputStream()
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            if (!scaled.compress(format, WEBP_QUALITY, out)) return@runCatching null
            val compressed = out.toByteArray()
            if (compressed.isNotEmpty() && compressed.size < rawBytes.size) {
                compressed to "webp"
            } else {
                null
            }
        } finally {
            scaled.recycle()
        }
    }.getOrNull()

    private fun findInArticleDir(dir: File, imgKey: String): LocalImage? {
        if (!dir.isDirectory) return null
        for (ext in KNOWN_EXTENSIONS) {
            val f = File(dir, "$imgKey.$ext")
            if (f.isFile && f.length() > 0L) {
                return LocalImage(file = f, mimeType = mimeTypeFromExtension(ext))
            }
        }
        return null
    }

    private fun articleDir(root: File, articleUrl: String): File? {
        val key = articleDirKey(articleUrl) ?: return null
        return File(root, key)
    }

    private fun computeStats(root: File): StorageStats {
        if (!root.isDirectory) return StorageStats()
        var articles = 0
        var images = 0
        var bytes = 0L
        root.listFiles()?.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") && it.length() > 0L }
                .orEmpty()
            if (files.isNotEmpty()) {
                articles++
                images += files.size
                bytes += files.sumOf { it.length() }
            }
        }
        return StorageStats(articleCount = articles, imageCount = images, totalBytes = bytes)
    }

    companion object {
        const val PERMANENT_DIR_NAME = "snapshot_images"
        const val TEMP_DIR_NAME = "reader_cache_images"

        internal const val MAX_IMAGES_PER_ARTICLE = 50
        internal const val MAX_SINGLE_IMAGE_BYTES = 10 * 1024 * 1024
        internal const val MAX_BYTES_PER_ARTICLE = 25L * 1024L * 1024L
        internal const val MAX_TEMP_CACHE_BYTES = 50L * 1024L * 1024L
        internal const val COMPRESS_THRESHOLD_BYTES = 500 * 1024
        private const val MAX_IMAGE_WIDTH_PX = 1440
        private const val WEBP_QUALITY = 82
        private const val MAX_CONCURRENT_DOWNLOADS = 3

        private val KNOWN_EXTENSIONS = listOf("webp", "jpg", "png", "gif", "svg", "avif", "bmp", "ico")
        private const val HEX = "0123456789abcdef"

        private val IMG_TAG_REGEX = Regex("""<img\b[^>]*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val SRC_ATTR_REGEX = Regex(
            """\bsrc\s*=\s*(?:"([^"]+)"|'([^']+)'|([^\s"'=<>`]+))""",
            RegexOption.IGNORE_CASE
        )
        private val SRCSET_ATTR_REGEX = Regex(
            """\s+\bsrcset\s*=\s*(?:"[^"]*"|'[^']*'|[^\s"'=<>`]+)""",
            RegexOption.IGNORE_CASE
        )
        private val PICTURE_SOURCE_REGEX = Regex(
            """<source\b[^>]*>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        @Volatile
        private var instance: SnapshotImageStore? = null

        fun get(context: Context): SnapshotImageStore =
            instance ?: synchronized(this) {
                instance ?: SnapshotImageStore(
                    permanentDir = File(context.applicationContext.filesDir, PERMANENT_DIR_NAME),
                    tempDir = File(context.applicationContext.cacheDir, TEMP_DIR_NAME)
                ).also { instance = it }
            }

        internal fun resetInstanceForTest() {
            synchronized(this) {
                instance = null
            }
        }

        /** 计算文章目录哈希键（基于 cleanShareUrl，与 `article_snapshots.cleanUrl` / `ReaderArticleCache` 同口径）。 */
        fun articleDirKey(articleUrl: String): String? {
            val clean = cleanShareUrl(articleUrl)
            return if (clean.isEmpty()) null else sha256Hex(clean)
        }

        /** 计算单张图片文件名哈希键（保留完整 query 参数，兼容带签名 CDN 如微信图床）。 */
        fun imageFileKey(imageUrl: String): String? {
            val norm = normalizeImageUrl(imageUrl) ?: return null
            return sha256Hex(norm)
        }

        /** 归一化图片 URL：解码常见 `&amp;`，只放行 http(s)。 */
        internal fun normalizeImageUrl(raw: String, baseUrl: String? = null): String? {
            val decoded = raw.trim().replace("&amp;", "&")
            if (decoded.isEmpty()) return null
            if (decoded.startsWith("data:", ignoreCase = true) ||
                decoded.startsWith("javascript:", ignoreCase = true) ||
                decoded.startsWith("blob:", ignoreCase = true) ||
                decoded.startsWith("about:", ignoreCase = true)
            ) {
                return null
            }
            val resolved = when {
                decoded.startsWith("http://", ignoreCase = true) ||
                    decoded.startsWith("https://", ignoreCase = true) -> decoded
                !baseUrl.isNullOrBlank() -> baseUrl.toHttpUrlOrNull()?.resolve(decoded)?.toString()
                else -> null
            } ?: return null
            return if (resolved.startsWith("http://", ignoreCase = true) ||
                resolved.startsWith("https://", ignoreCase = true)
            ) {
                resolved
            } else {
                null
            }
        }

        /** 从清洗后的正文 HTML 中提取所有去重后的外链图片 URL（最多 [MAX_IMAGES_PER_ARTICLE] 张）。 */
        fun extractImageUrls(html: String, baseUrl: String): List<String> {
            if (html.isBlank()) return emptyList()
            val out = LinkedHashSet<String>()
            for (tagMatch in IMG_TAG_REGEX.findAll(html)) {
                val srcMatch = SRC_ATTR_REGEX.find(tagMatch.value) ?: continue
                val rawSrc = srcMatch.groupValues[1].ifEmpty {
                    srcMatch.groupValues[2].ifEmpty { srcMatch.groupValues[3] }
                }
                val normalized = normalizeImageUrl(rawSrc, baseUrl) ?: continue
                out.add(normalized)
                if (out.size >= MAX_IMAGES_PER_ARTICLE) break
            }
            return out.toList()
        }

        /**
         * 当 `<img>` 已具备有效 `http(s)` 的 `src` 时移除其冗余 `srcset` 属性并剥离 `<picture>` 内的 `<source>`，
         * 避免 WebView 阅读模式在离线时请求多分辨率变体 URL 导致本地图片缓存未命中。
         */
        fun stripRedundantSrcset(html: String): String {
            if (html.isBlank()) return html
            val withoutSource = PICTURE_SOURCE_REGEX.replace(html, "")
            return IMG_TAG_REGEX.replace(withoutSource) { match ->
                val tag = match.value
                val srcMatch = SRC_ATTR_REGEX.find(tag) ?: return@replace tag
                val rawSrc = srcMatch.groupValues[1].ifEmpty {
                    srcMatch.groupValues[2].ifEmpty { srcMatch.groupValues[3] }
                }
                if (normalizeImageUrl(rawSrc) == null) return@replace tag
                SRCSET_ATTR_REGEX.replace(tag, "")
            }
        }

        /** 结合文件头魔数、Content-Type 与 URL 扩展名识别真实图片格式，防止把 HTML 错误页当图片存盘。 */
        internal fun detectImageExtension(bytes: ByteArray, contentType: String?, url: String): String? {
            if (bytes.size < 4) return null
            // 1. 魔数嗅探（最可靠）
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
            ) return "png"
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
                return "jpg"
            }
            if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()) {
                return "gif"
            }
            if (bytes.size >= 12 &&
                bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
                bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
            ) return "webp"
            if (bytes.size >= 12 &&
                bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
                bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
            ) {
                val brand = String(bytes, 8, 4, Charsets.US_ASCII).lowercase(Locale.US)
                if (brand == "avif" || brand == "avis") return "avif"
            }
            if (bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) return "bmp"
            if (bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
                bytes[2] == 0x01.toByte() && bytes[3] == 0x00.toByte()
            ) return "ico"

            // SVG 文本嗅探（只看前 256 字节，明确排除 <!DOCTYPE html / <html）
            val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8).trimStart()
            if (head.startsWith("<svg", ignoreCase = true) ||
                (head.startsWith("<?xml", ignoreCase = true) && head.contains("<svg", ignoreCase = true))
            ) {
                return "svg"
            }

            // 明确拒绝 HTML / JSON 文本响应
            if (head.startsWith("<!DOCTYPE", ignoreCase = true) ||
                head.startsWith("<html", ignoreCase = true) ||
                head.startsWith("{")
            ) {
                return null
            }

            // 2. 回退 Content-Type（仅限明确 image/*）
            val ct = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
            return when (ct) {
                "image/webp" -> "webp"
                "image/jpeg", "image/jpg" -> "jpg"
                "image/png" -> "png"
                "image/gif" -> "gif"
                "image/svg+xml" -> "svg"
                "image/avif" -> "avif"
                "image/bmp" -> "bmp"
                "image/x-icon", "image/vnd.microsoft.icon" -> "ico"
                else -> {
                    if (ct.startsWith("image/")) {
                        val pathExt = url.substringBefore('?').substringBefore('#')
                            .substringAfterLast('.', "").lowercase(Locale.US)
                        if (pathExt in KNOWN_EXTENSIONS) pathExt else "jpg"
                    } else {
                        null
                    }
                }
            }
        }

        fun mimeTypeFromExtension(ext: String): String = when (ext.lowercase(Locale.US)) {
            "webp" -> "image/webp"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "avif" -> "image/avif"
            "bmp" -> "image/bmp"
            "ico" -> "image/x-icon"
            else -> "application/octet-stream"
        }

        internal fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return buildString(digest.size * 2) {
                for (b in digest) {
                    val v = b.toInt() and 0xFF
                    append(HEX[v ushr 4])
                    append(HEX[v and 0x0F])
                }
            }
        }
    }
}
