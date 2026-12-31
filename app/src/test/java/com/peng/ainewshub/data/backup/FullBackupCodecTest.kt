package com.peng.ainewshub.data.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * [FullBackupCodec] 单元测试：
 *  - manifest / prefs 编解码及绝不包含 apiKey 契约；
 *  - 流式打包（DB/偏好/翻译缓存/永久与临时离线图片/阅读缓存）与秒级 peekManifest + 完整解压保真；
 *  - 预压缩图片采用 ZipEntry.STORED 跳过二次压缩；
 *  - 路径穿越与 Zip Bomb 防护。
 */
class FullBackupCodecTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `流式写入完整 ZIP 后可秒级预览并无损解压全部模块且图片走 STORED`() {
        val dbFile = tempFolder.newFile("ainewshub.db").apply {
            writeBytes("SQLite format 3\u0000mock-db-payload-0123456789".toByteArray(Charsets.UTF_8))
        }
        val translationsFile = tempFolder.newFile("hn_translations.json").apply {
            writeText("""{"abc":{"text":"译文"}}""", Charsets.UTF_8)
        }
        val snapshotImgDir = tempFolder.newFolder("snapshot_images")
        val artDir = File(snapshotImgDir, "art_hash_1").apply { mkdirs() }
        val imgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5)
        File(artDir, "img_hash_1.png").writeBytes(imgBytes)
        File(artDir, "ignore.tmp").writeBytes(byteArrayOf(9, 9, 9))

        val readerCacheDir = tempFolder.newFolder("reader_cache")
        File(readerCacheDir, "rc1.json").writeText("""{"title":"Cached"}""", Charsets.UTF_8)

        val readerCacheImgDir = tempFolder.newFolder("reader_cache_images")
        File(readerCacheImgDir, "rc1/pic.webp").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(10, 20, 30, 40))
        }

        val manifest = FullBackupManifest(
            appVersion = "2.4.0",
            dbVersion = 9,
            exportedAt = 1_800_000_000_000L,
            readLaterCount = 3,
            favoritesCount = 12,
            favoriteGroupsCount = 2,
            excerptsCount = 5,
            aiSummariesCount = 4,
            snapshotsCount = 10,
            browseHistoryCount = 88,
            searchItemsCount = 450,
            snapshotImageCount = 1,
            readerCacheCount = 1,
            readerCacheImageCount = 1,
            hasPrefs = true,
            hasTranslations = true,
            hasReaderCache = true
        )
        val prefs = FullBackupPrefsPayload(
            themeMode = "Dark",
            fontScale = "Large",
            language = "ZH_CN",
            sourceOrder = listOf("hackernews", "github_trending"),
            searchHistory = listOf("Claude", "Agent"),
            summarySeen = mapOf("hackernews" to 123456L),
            onboardingDone = true,
            clipboardLinkDetect = true,
            autoReaderHosts = setOf("openai.com", "anthropic.com"),
            translateEnabled = true,
            summaryEnabled = true,
            summaryThinkingEnabled = true,
            summaryReasoningEffort = "HIGH",
            aiUsageJson = """{"deepseek-flash@2026-12":{"p":100,"c":50,"n":1}}"""
        )

        val zipFile = tempFolder.newFile("full-backup.zip")
        zipFile.outputStream().use { out ->
            FullBackupCodec.writeArchive(
                outputStream = out,
                manifest = manifest,
                dbFile = dbFile,
                prefs = prefs,
                translationsFile = translationsFile,
                snapshotImagesDir = snapshotImgDir,
                readerCacheDir = readerCacheDir,
                readerCacheImagesDir = readerCacheImgDir
            )
        }

        // 魔数判定与图片压缩方式断言
        val header = ByteArray(4)
        zipFile.inputStream().use { it.read(header) }
        assertTrue(FullBackupCodec.isZipMagic(header))
        assertFalse(FullBackupCodec.isZipMagic("""{"app":"com.peng.ainewshub"}""".toByteArray()))

        ZipFile(zipFile).use { zf ->
            val pngEntry = zf.getEntry("snapshot_images/art_hash_1/img_hash_1.png")
            assertEquals(ZipEntry.STORED, pngEntry.method)
            val dbEntry = zf.getEntry("ainewshub.db")
            assertEquals(ZipEntry.DEFLATED, dbEntry.method)
            assertNull(zf.getEntry("snapshot_images/art_hash_1/ignore.tmp"))
        }

        // peekManifest 精确还原全部元数据
        val peeked = zipFile.inputStream().use { FullBackupCodec.peekManifest(it) }
        assertEquals(manifest, peeked)

        // 完整解压到暂存目录校验全部内容与零 apiKey
        val staging = tempFolder.newFolder("staging")
        val extractedManifest = zipFile.inputStream().use {
            FullBackupCodec.extractArchiveToStaging(it, staging)
        }
        assertEquals(manifest, extractedManifest)
        assertArrayEquals(dbFile.readBytes(), File(staging, "ainewshub.db").readBytes())
        assertArrayEquals(imgBytes, File(staging, "snapshot_images/art_hash_1/img_hash_1.png").readBytes())
        assertEquals("""{"title":"Cached"}""", File(staging, "reader_cache/rc1.json").readText())
        assertEquals("""{"abc":{"text":"译文"}}""", File(staging, "translations.json").readText())

        val prefsRaw = File(staging, "prefs.json").readText()
        assertFalse("prefs.json must never contain apiKey", prefsRaw.contains("apiKey", ignoreCase = true))
        assertFalse("prefs.json must never contain api_key", prefsRaw.contains("api_key", ignoreCase = true))
        assertEquals(prefs, FullBackupCodec.decodePrefs(prefsRaw))
    }

    @Test
    fun `sanitizeEntryName 与解压严格拦截路径穿越和未知目录`() {
        assertNull(FullBackupCodec.sanitizeEntryName("../evil.db"))
        assertNull(FullBackupCodec.sanitizeEntryName("/etc/passwd"))
        assertNull(FullBackupCodec.sanitizeEntryName("snapshot_images/../../a.png"))
        assertNull(FullBackupCodec.sanitizeEntryName("unknown_dir/file.txt"))
        assertEquals("ainewshub.db", FullBackupCodec.sanitizeEntryName("ainewshub.db"))
        assertEquals(
            "snapshot_images/abc/def.webp",
            FullBackupCodec.sanitizeEntryName("snapshot_images/abc/def.webp")
        )

        val maliciousBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("../escape.txt"))
                zos.write("boom".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

        try {
            FullBackupCodec.extractArchiveToStaging(
                ByteArrayInputStream(maliciousBytes),
                tempFolder.newFolder("bad_staging")
            )
            fail("Expected InvalidFormat for zip path traversal")
        } catch (_: BackupException.InvalidFormat) {
            // expected
        }
    }

    @Test
    fun `超过总解压字节上限立即抛出 FileTooLarge 防 Zip Bomb`() {
        val dbFile = tempFolder.newFile("big.db").apply { writeBytes(ByteArray(4096) { 1 }) }
        val manifest = FullBackupManifest(dbVersion = 9, exportedAt = 1000L)
        val baos = ByteArrayOutputStream()
        FullBackupCodec.writeArchive(outputStream = baos, manifest = manifest, dbFile = dbFile)

        try {
            FullBackupCodec.extractArchiveToStaging(
                inputStream = ByteArrayInputStream(baos.toByteArray()),
                stagingDir = tempFolder.newFolder("bomb_staging"),
                maxTotalBytes = 1024L
            )
            fail("Expected FileTooLarge when total uncompressed size exceeds cap")
        } catch (_: BackupException.FileTooLarge) {
            // expected
        }
    }

    @Test
    fun `decodeManifest 拦截非本应用与更高版本格式`() {
        try {
            FullBackupCodec.decodeManifest("""{"app":"other.app","formatVersion":1,"dbVersion":9}""")
            fail("Expected InvalidFormat")
        } catch (_: BackupException.InvalidFormat) {
            // expected
        }

        try {
            FullBackupCodec.decodeManifest(
                """{"app":"${BackupDocument.APP_ID}","formatVersion":99,"dbVersion":9}"""
            )
            fail("Expected UnsupportedSchemaVersion")
        } catch (e: BackupException.UnsupportedSchemaVersion) {
            assertEquals(99, e.version)
        }
    }
}
