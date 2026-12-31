package com.peng.ainewshub.data.backup

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 完整换机备份包（`.zip`）的纯标准库流式编解码器（零第三方依赖、零反射）。
 *
 * 包内目录结构：
 * ```text
 * manifest.json                  # 清单元信息（放在首位，导入前毫秒级预览）
 * ainewshub.db                   # 一致性单文件 SQLite 数据库（全部 9 张表，DEFLATED）
 * prefs.json                     # 非敏感显示偏好 + AI 开关/用量（刻意不含 api_key）
 * translations.json              # 可选：AI 翻译缓存（hn_translations.json）
 * snapshot_images/<art>/<img.ext># 永久离线正文图片（STORED 跳过二次压缩）
 * reader_cache/<art>.json        # 可选：14 天临时阅读正文缓存（DEFLATED）
 * reader_cache_images/<art>/...  # 可选：14 天临时阅读缓存图片（STORED）
 * ```
 *
 * 安全护栏：
 *  - 严格校验 `ZipEntry.name`：拒绝 `..`、绝对路径、反斜杠及白名单外的任何路径；
 *  - 防 Zip Bomb：单 JSON ≤ 32 MB、单图片 ≤ 15 MB、单 DB ≤ 512 MB、总解压字节 ≤ 1 GB。
 */
object FullBackupCodec {

    const val ENTRY_MANIFEST = "manifest.json"
    const val ENTRY_DATABASE = "ainewshub.db"
    const val ENTRY_PREFS = "prefs.json"
    const val ENTRY_TRANSLATIONS = "translations.json"
    const val PREFIX_SNAPSHOT_IMAGES = "snapshot_images/"
    const val PREFIX_READER_CACHE = "reader_cache/"
    const val PREFIX_READER_CACHE_IMAGES = "reader_cache_images/"

    internal const val MAX_JSON_ENTRY_BYTES = 32L * 1024L * 1024L
    internal const val MAX_IMAGE_ENTRY_BYTES = 15L * 1024L * 1024L
    internal const val MAX_DB_ENTRY_BYTES = 512L * 1024L * 1024L
    internal const val MAX_TOTAL_UNCOMPRESSED_BYTES = 1024L * 1024L * 1024L

    private val PRECOMPRESSED_EXTENSIONS = setOf("webp", "jpg", "jpeg", "png", "gif", "avif")
    private val ALLOWED_EXACT_ENTRIES = setOf(
        ENTRY_MANIFEST,
        ENTRY_DATABASE,
        ENTRY_PREFS,
        ENTRY_TRANSLATIONS
    )
    private val ALLOWED_PREFIXES = listOf(
        PREFIX_SNAPSHOT_IMAGES,
        PREFIX_READER_CACHE,
        PREFIX_READER_CACHE_IMAGES
    )

    /** 判定输入流前 4 字节是否为 ZIP 魔数（`PK\x03\x04`）。 */
    fun isZipMagic(header: ByteArray): Boolean =
        header.size >= 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()

    /**
     * 校验 ZIP entry 名称是否合法且在白名单内；非法返回 null。
     * 杜绝路径穿越（`../`）、绝对路径与未知文件注入。
     */
    fun sanitizeEntryName(rawName: String): String? {
        val name = rawName.trim()
        if (name.isEmpty() || name.startsWith("/") || name.contains('\\') || name.contains('\u0000')) {
            return null
        }
        val segments = name.split('/')
        if (segments.any { it == ".." || it == "." || it.isEmpty() }) {
            return null
        }
        if (name in ALLOWED_EXACT_ENTRIES) return name
        if (ALLOWED_PREFIXES.any { name.startsWith(it) && name.length > it.length }) {
            return name
        }
        return null
    }

    /** 编码 [FullBackupManifest] 为 UTF-8 JSON。 */
    fun encodeManifest(m: FullBackupManifest): String = JSONObject().apply {
        put("app", m.app)
        put("formatVersion", m.formatVersion)
        if (m.appVersion.isNotBlank()) put("appVersion", m.appVersion)
        put("dbVersion", m.dbVersion)
        put("exportedAt", m.exportedAt)
        put("readLaterCount", m.readLaterCount)
        put("favoritesCount", m.favoritesCount)
        put("favoriteGroupsCount", m.favoriteGroupsCount)
        put("excerptsCount", m.excerptsCount)
        put("aiSummariesCount", m.aiSummariesCount)
        put("snapshotsCount", m.snapshotsCount)
        put("browseHistoryCount", m.browseHistoryCount)
        put("searchItemsCount", m.searchItemsCount)
        put("snapshotImageCount", m.snapshotImageCount)
        put("readerCacheCount", m.readerCacheCount)
        put("readerCacheImageCount", m.readerCacheImageCount)
        put("hasPrefs", m.hasPrefs)
        put("hasTranslations", m.hasTranslations)
        put("hasReaderCache", m.hasReaderCache)
    }.toString(2)

    /** 解码并校验 [FullBackupManifest]。 */
    fun decodeManifest(raw: String): FullBackupManifest {
        val root = try {
            JSONObject(raw.trim())
        } catch (e: Exception) {
            throw BackupException.InvalidFormat("Invalid manifest JSON: ${e.message}")
        }
        val app = root.optString("app", "")
        if (app != BackupDocument.APP_ID) {
            throw BackupException.InvalidFormat("Unrecognized archive app id: $app")
        }
        val formatVersion = root.optInt("formatVersion", -1)
        if (formatVersion < 1) {
            throw BackupException.InvalidFormat("Missing or invalid formatVersion")
        }
        if (formatVersion > FullBackupManifest.CURRENT_FORMAT_VERSION) {
            throw BackupException.UnsupportedSchemaVersion(formatVersion)
        }
        val dbVersion = root.optInt("dbVersion", -1)
        if (dbVersion < 1) {
            throw BackupException.InvalidFormat("Missing or invalid dbVersion")
        }
        return FullBackupManifest(
            app = app,
            formatVersion = formatVersion,
            appVersion = root.optString("appVersion", ""),
            dbVersion = dbVersion,
            exportedAt = root.optLong("exportedAt", 0L).coerceAtLeast(0L),
            readLaterCount = root.optInt("readLaterCount", 0).coerceAtLeast(0),
            favoritesCount = root.optInt("favoritesCount", 0).coerceAtLeast(0),
            favoriteGroupsCount = root.optInt("favoriteGroupsCount", 0).coerceAtLeast(0),
            excerptsCount = root.optInt("excerptsCount", 0).coerceAtLeast(0),
            aiSummariesCount = root.optInt("aiSummariesCount", 0).coerceAtLeast(0),
            snapshotsCount = root.optInt("snapshotsCount", 0).coerceAtLeast(0),
            browseHistoryCount = root.optInt("browseHistoryCount", 0).coerceAtLeast(0),
            searchItemsCount = root.optInt("searchItemsCount", 0).coerceAtLeast(0),
            snapshotImageCount = root.optInt("snapshotImageCount", 0).coerceAtLeast(0),
            readerCacheCount = root.optInt("readerCacheCount", 0).coerceAtLeast(0),
            readerCacheImageCount = root.optInt("readerCacheImageCount", 0).coerceAtLeast(0),
            hasPrefs = root.optBoolean("hasPrefs", false),
            hasTranslations = root.optBoolean("hasTranslations", false),
            hasReaderCache = root.optBoolean("hasReaderCache", false)
        )
    }

    /** 编码非敏感偏好载荷为 JSON（绝不含 `api_key`）。 */
    fun encodePrefs(p: FullBackupPrefsPayload): String = JSONObject().apply {
        put("themeMode", p.themeMode)
        put("fontScale", p.fontScale)
        put("language", p.language)
        put("sourceOrder", JSONArray().apply { p.sourceOrder.forEach { put(it) } })
        put("searchHistory", JSONArray().apply { p.searchHistory.forEach { put(it) } })
        put("summarySeen", JSONObject().apply { p.summarySeen.forEach { (k, v) -> put(k, v) } })
        put("onboardingDone", p.onboardingDone)
        put("clipboardLinkDetect", p.clipboardLinkDetect)
        put("autoReaderHosts", JSONArray().apply { p.autoReaderHosts.sorted().forEach { put(it) } })
        put("translateEnabled", p.translateEnabled)
        put("summaryEnabled", p.summaryEnabled)
        put("summaryThinkingEnabled", p.summaryThinkingEnabled)
        put("summaryReasoningEffort", p.summaryReasoningEffort)
        if (p.aiUsageJson.isNotBlank()) {
            put("aiUsageJson", p.aiUsageJson)
        }
    }.toString(2)

    /** 解码非敏感偏好载荷 JSON。 */
    fun decodePrefs(raw: String): FullBackupPrefsPayload {
        val root = try {
            JSONObject(raw.trim())
        } catch (e: Exception) {
            throw BackupException.InvalidFormat("Invalid prefs JSON: ${e.message}")
        }
        val summarySeenObj = root.optJSONObject("summarySeen")
        val summarySeen = LinkedHashMap<String, Long>()
        if (summarySeenObj != null) {
            val keys = summarySeenObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = summarySeenObj.optLong(k, 0L)
                if (k.isNotBlank() && v > 0L) summarySeen[k] = v
            }
        }
        return FullBackupPrefsPayload(
            themeMode = root.optString("themeMode", "System"),
            fontScale = root.optString("fontScale", "Standard"),
            language = root.optString("language", "SYSTEM"),
            sourceOrder = root.optJSONArray("sourceOrder").toStringList(),
            searchHistory = root.optJSONArray("searchHistory").toStringList(),
            summarySeen = summarySeen,
            onboardingDone = root.optBoolean("onboardingDone", true),
            clipboardLinkDetect = root.optBoolean("clipboardLinkDetect", false),
            autoReaderHosts = root.optJSONArray("autoReaderHosts").toStringList().toSet(),
            translateEnabled = root.optBoolean("translateEnabled", false),
            summaryEnabled = root.optBoolean("summaryEnabled", false),
            summaryThinkingEnabled = root.optBoolean("summaryThinkingEnabled", false),
            summaryReasoningEffort = root.optString("summaryReasoningEffort", "DEFAULT"),
            aiUsageJson = root.optString("aiUsageJson", "")
        )
    }

    /**
     * 流式写入完整换机备份 ZIP。
     * 文本与 SQLite 文件走 DEFLATE；已压缩图片走 STORED（避免无意义二次压缩大幅提速）。
     */
    fun writeArchive(
        outputStream: OutputStream,
        manifest: FullBackupManifest,
        dbFile: File,
        prefs: FullBackupPrefsPayload? = null,
        translationsFile: File? = null,
        snapshotImagesDir: File? = null,
        readerCacheDir: File? = null,
        readerCacheImagesDir: File? = null,
        onProgress: (FullBackupProgress) -> Unit = {}
    ) {
        val snapshotFiles = collectExportFiles(snapshotImagesDir)
        val readerCacheFiles = collectExportFiles(readerCacheDir)
        val readerCacheImageFiles = collectExportFiles(readerCacheImagesDir)
        val totalMediaFiles = snapshotFiles.size + readerCacheFiles.size + readerCacheImageFiles.size

        ZipOutputStream(BufferedOutputStream(outputStream, 64 * 1024)).use { zos ->
            // 1. manifest.json 放首位，导入预览无需扫描整个大文件
            writeDeflatedBytes(zos, ENTRY_MANIFEST, encodeManifest(manifest).toByteArray(Charsets.UTF_8))

            // 2. 一致性 SQLite 数据库（DEFLATED，内含大量 HTML 文本压缩比极高）
            onProgress(FullBackupProgress(FullBackupProgress.Stage.PACKING_DB))
            writeFileEntry(zos, ENTRY_DATABASE, dbFile, useStored = false)

            // 3. 偏好设置与翻译缓存
            if (prefs != null) {
                writeDeflatedBytes(zos, ENTRY_PREFS, encodePrefs(prefs).toByteArray(Charsets.UTF_8))
            }
            if (translationsFile != null && translationsFile.isFile && translationsFile.length() > 0L) {
                writeFileEntry(zos, ENTRY_TRANSLATIONS, translationsFile, useStored = false)
            }

            // 4. 离线图片与 14 天阅读缓存
            var done = 0
            fun packGroup(files: List<Pair<String, File>>, prefix: String) {
                for ((relPath, file) in files) {
                    val entryName = prefix + relPath
                    val ext = file.extension.lowercase(Locale.US)
                    writeFileEntry(zos, entryName, file, useStored = ext in PRECOMPRESSED_EXTENSIONS)
                    done++
                    if (done == 1 || done % 8 == 0 || done == totalMediaFiles) {
                        onProgress(
                            FullBackupProgress(
                                stage = FullBackupProgress.Stage.PACKING_IMAGES,
                                current = done,
                                total = totalMediaFiles
                            )
                        )
                    }
                }
            }
            packGroup(snapshotFiles, PREFIX_SNAPSHOT_IMAGES)
            packGroup(readerCacheFiles, PREFIX_READER_CACHE)
            packGroup(readerCacheImageFiles, PREFIX_READER_CACHE_IMAGES)
            zos.finish()
            zos.flush()
        }
    }

    /** 仅读取 ZIP 内的 `manifest.json` 用于导入前秒级预览（不解压其余大文件）。 */
    fun peekManifest(inputStream: InputStream): FullBackupManifest {
        ZipInputStream(BufferedInputStream(inputStream, 32 * 1024)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) continue
                val cleanName = sanitizeEntryName(entry.name) ?: continue
                if (cleanName == ENTRY_MANIFEST) {
                    val bytes = readBoundedEntry(zis, MAX_JSON_ENTRY_BYTES)
                    return decodeManifest(bytes.toString(Charsets.UTF_8))
                }
            }
        }
        throw BackupException.InvalidFormat("Missing manifest.json in backup archive")
    }

    /**
     * 流式解压完整备份包到 [stagingDir]，强制执行路径白名单与 Zip Bomb 上限校验。
     * 返回校验后的 [FullBackupManifest]。
     */
    fun extractArchiveToStaging(
        inputStream: InputStream,
        stagingDir: File,
        maxTotalBytes: Long = MAX_TOTAL_UNCOMPRESSED_BYTES,
        onProgress: (FullBackupProgress) -> Unit = {}
    ): FullBackupManifest {
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        stagingDir.mkdirs()

        val stagingCanonical = stagingDir.canonicalFile
        var manifest: FullBackupManifest? = null
        var hasDatabase = false
        var totalExtracted = 0L
        var fileCount = 0

        ZipInputStream(BufferedInputStream(inputStream, 64 * 1024)).use { zis ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) continue

                val safeName = sanitizeEntryName(entry.name)
                    ?: throw BackupException.InvalidFormat("Unsafe or unrecognized zip entry: ${entry.name}")

                val entryLimit = maxBytesForEntry(safeName)
                val target = File(stagingCanonical, safeName)
                // 二次 canonical 防御，彻底杜绝路径穿越
                val targetCanonical = target.canonicalFile
                if (!targetCanonical.path.startsWith(stagingCanonical.path + File.separator)) {
                    throw BackupException.InvalidFormat("Zip entry escapes staging dir: ${entry.name}")
                }
                targetCanonical.parentFile?.mkdirs()

                var entryBytes = 0L
                targetCanonical.outputStream().buffered(32 * 1024).use { out ->
                    while (true) {
                        val read = zis.read(buf)
                        if (read <= 0) break
                        entryBytes += read
                        totalExtracted += read
                        if (entryBytes > entryLimit || totalExtracted > maxTotalBytes) {
                            throw BackupException.FileTooLarge(
                                maxTotalBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                            )
                        }
                        out.write(buf, 0, read)
                    }
                    out.flush()
                }

                if (safeName == ENTRY_MANIFEST) {
                    manifest = decodeManifest(targetCanonical.readText(Charsets.UTF_8))
                } else if (safeName == ENTRY_DATABASE) {
                    hasDatabase = entryBytes > 0L
                }

                fileCount++
                if (fileCount == 1 || fileCount % 10 == 0) {
                    onProgress(FullBackupProgress(FullBackupProgress.Stage.EXTRACTING, current = fileCount))
                }
            }
        }

        val resolvedManifest = manifest
            ?: throw BackupException.InvalidFormat("Backup archive missing manifest.json")
        if (!hasDatabase) {
            throw BackupException.CorruptedDatabase("Backup archive missing ainewshub.db")
        }
        return resolvedManifest
    }

    private fun maxBytesForEntry(entryName: String): Long = when {
        entryName == ENTRY_DATABASE -> MAX_DB_ENTRY_BYTES
        entryName == ENTRY_MANIFEST ||
            entryName == ENTRY_PREFS ||
            entryName == ENTRY_TRANSLATIONS ||
            entryName.startsWith(PREFIX_READER_CACHE) -> MAX_JSON_ENTRY_BYTES
        else -> MAX_IMAGE_ENTRY_BYTES
    }

    private fun collectExportFiles(rootDir: File?): List<Pair<String, File>> {
        if (rootDir == null || !rootDir.isDirectory) return emptyList()
        val rootPath = rootDir.canonicalPath
        val out = ArrayList<Pair<String, File>>()
        rootDir.walkTopDown().forEach { f ->
            if (!f.isFile || f.name.endsWith(".tmp") || f.length() <= 0L) return@forEach
            val rel = f.canonicalPath.removePrefix(rootPath).trimStart(File.separatorChar)
                .replace(File.separatorChar, '/')
            if (rel.isNotEmpty() && !rel.contains("..")) {
                out.add(rel to f)
            }
        }
        out.sortBy { it.first }
        return out
    }

    private fun writeDeflatedBytes(zos: ZipOutputStream, entryName: String, bytes: ByteArray) {
        val entry = ZipEntry(entryName).apply {
            method = ZipEntry.DEFLATED
        }
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun writeFileEntry(
        zos: ZipOutputStream,
        entryName: String,
        file: File,
        useStored: Boolean
    ) {
        val entry = ZipEntry(entryName)
        if (useStored) {
            val (size, crc) = computeSizeAndCrc32(file)
            entry.method = ZipEntry.STORED
            entry.size = size
            entry.compressedSize = size
            entry.crc = crc
        } else {
            entry.method = ZipEntry.DEFLATED
        }
        zos.putNextEntry(entry)
        file.inputStream().buffered(32 * 1024).use { input ->
            input.copyTo(zos, bufferSize = 32 * 1024)
        }
        zos.closeEntry()
    }

    private fun computeSizeAndCrc32(file: File): Pair<Long, Long> {
        val crc = CRC32()
        var size = 0L
        val buf = ByteArray(32 * 1024)
        file.inputStream().buffered(32 * 1024).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                crc.update(buf, 0, read)
                size += read
            }
        }
        return size to crc.value
    }

    private fun readBoundedEntry(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw BackupException.FileTooLarge(maxBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val out = ArrayList<String>(length())
        for (i in 0 until length()) {
            if (isNull(i)) continue
            val s = optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }
}
