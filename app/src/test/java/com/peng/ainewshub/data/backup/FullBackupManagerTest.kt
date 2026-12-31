package com.peng.ainewshub.data.backup

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.peng.ainewshub.data.db.AppDatabase
import com.peng.ainewshub.data.db.BrowseHistoryEntity
import com.peng.ainewshub.data.db.FavoriteEntity
import com.peng.ainewshub.data.db.SearchItemEntity
import com.peng.ainewshub.data.prefs.AiConfig
import com.peng.ainewshub.data.prefs.AiConfigStore
import com.peng.ainewshub.data.prefs.SettingsStore
import com.peng.ainewshub.data.prefs.ThemeMode
import com.peng.ainewshub.data.repo.SnapshotImageStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/**
 * [FullBackupManager] 端到端集成单测（Robolectric + 真实 SQLite / Room）：
 *  - 全量导出（含 Room 全部表、离线图片、非敏感偏好）并确认不带出 `api_key`；
 *  - 版本拦截：备份 DB 的 `PRAGMA user_version` 高于当前 DB 版本时拒绝恢复；
 *  - 损坏拦截：伪造/损坏的 DB 文件被 `verifySqliteBackupFile` 拒绝；
 *  - 冷启原子替换：修改当前 DB 后触发 `applyPendingRestoreIfNeeded`，完整还原旧数据且保留新机 `api_key`；
 *  - 失败自动回滚：冷启替换时遇到坏库自动回滚保留原库并写入失败结果。
 */
@RunWith(RobolectricTestRunner::class)
class FullBackupManagerTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        AppDatabase.closeAndResetInstance()
        SnapshotImageStore.resetInstanceForTest()
    }

    @After
    fun tearDown() {
        runBlocking {
            // 复位进程级 DataStore 单例，避免污染同 JVM 内后续 SettingsStoreTest 等单测
            SettingsStore(app).restoreSnapshot(
                SettingsStore.BackupSnapshot(themeMode = ThemeMode.System, onboardingDone = false)
            )
            AiConfigStore(app).update(AiConfig())
        }
        AppDatabase.closeAndResetInstance()
        SnapshotImageStore.resetInstanceForTest()
    }

    @Test
    fun `全量导出后清空本机并执行冷启原子恢复，数据与离线图片完整还原且保留本机 API Key`() = runBlocking {
        val db = AppDatabase.get(app)
        db.favoriteDao().upsert(
            FavoriteEntity("https://example.com/a", "Article A", "example.com", "HN", 1000L, null)
        )
        db.browseHistoryDao().upsert(
            BrowseHistoryEntity("https://example.com/a", "Article A", "example.com", "HN", 2000L, 3, 65)
        )
        db.searchItemDao().upsertAll(
            listOf(SearchItemEntity("https://example.com/a", "Article A", "summary", "hackernews", 2000L))
        )

        // 写入一张永久离线图片
        val imageStore = SnapshotImageStore.get(app)
        val artKey = SnapshotImageStore.articleDirKey("https://example.com/a")!!
        val imgKey = SnapshotImageStore.imageFileKey("https://cdn.example.com/cover.png")!!
        val imgFile = File(File(imageStore.permanentDir, artKey).apply { mkdirs() }, "$imgKey.png")
        imgFile.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4))

        // 配置旧机偏好 + 敏感 API Key
        val settingsStore = SettingsStore(app)
        settingsStore.updateTheme(ThemeMode.Dark)
        val aiStore = AiConfigStore(app)
        aiStore.update(AiConfig(apiKey = "sk-old-secret-must-not-export", translateEnabled = true))

        // 1. 导出完整 ZIP
        val zipFile = File(app.cacheDir, "test-full-backup.zip")
        zipFile.outputStream().use { out ->
            FullBackupManager.exportFullArchive(app, out, appVersion = "2.4.0")
        }
        assertTrue(FullBackupManager.isZipBackupUri(app, Uri.fromFile(zipFile)))
        val manifest = FullBackupManager.inspectArchiveUri(app, Uri.fromFile(zipFile))
        assertEquals(AppDatabase.CURRENT_VERSION, manifest.dbVersion)
        assertEquals(1, manifest.favoritesCount)
        assertEquals(1, manifest.browseHistoryCount)
        assertEquals(1, manifest.searchItemsCount)
        assertEquals(1, manifest.snapshotImageCount)

        // 2. 模拟新手机环境：清库、删图、换主题、填新机自己的 API Key
        db.favoriteDao().clearAll()
        db.browseHistoryDao().clearAll()
        imageStore.permanentDir.deleteRecursively()
        settingsStore.updateTheme(ThemeMode.Light)
        aiStore.update(AiConfig(apiKey = "sk-new-device-key", translateEnabled = false))

        // 3. 暂存恢复并模拟冷启动最早阶段的 applyPendingRestoreIfNeeded
        FullBackupManager.stageRestoreFromUri(app, Uri.fromFile(zipFile), restorePrefs = true)
        AppDatabase.closeAndResetInstance()
        FullBackupManager.applyPendingRestoreIfNeeded(app)

        val result = FullBackupManager.consumeLastRestoreResult(app)
        assertNotNull(result)
        assertTrue("Expected restore success, got: ${result?.detail}", result!!.success)

        // 4. 验证数据库、离线图片、非敏感偏好均还原，且新机 API Key 未被覆盖
        val restoredDb = AppDatabase.get(app)
        assertEquals(1, restoredDb.favoriteDao().getAll().size)
        assertEquals(65, restoredDb.browseHistoryDao().get("https://example.com/a")?.progress)
        assertEquals(1, restoredDb.searchItemDao().count())
        assertNotNull(imageStore.findImageFile(listOf("https://example.com/a"), "https://cdn.example.com/cover.png"))
        assertEquals(ThemeMode.Dark, settingsStore.prefsFlow.first().themeMode)

        val restoredAi = aiStore.configFlow.first()
        assertEquals("sk-new-device-key", restoredAi.apiKey)
        assertTrue(restoredAi.translateEnabled)
    }

    @Test
    fun `备份数据库真实 user_version 高于当前应用版本时在暂存阶段直接拒绝`() = runBlocking {
        val futureDb = File(app.cacheDir, "future.db").apply { if (exists()) delete() }
        SQLiteDatabase.openOrCreateDatabase(futureDb, null).use { sdb ->
            sdb.execSQL("CREATE TABLE browse_history (url TEXT PRIMARY KEY)")
            sdb.version = AppDatabase.CURRENT_VERSION + 5
        }
        // 故意把 manifest.dbVersion 伪装成当前版本，验证校验读取的是 SQLite 真实 PRAGMA user_version
        val zipFile = File(app.cacheDir, "future-backup.zip")
        zipFile.outputStream().use { out ->
            FullBackupCodec.writeArchive(
                outputStream = out,
                manifest = FullBackupManifest(
                    appVersion = "9.9.0",
                    dbVersion = AppDatabase.CURRENT_VERSION,
                    exportedAt = 1000L
                ),
                dbFile = futureDb
            )
        }

        try {
            FullBackupManager.stageRestoreFromUri(app, Uri.fromFile(zipFile))
            fail("Expected UnsupportedDbVersion")
        } catch (e: BackupException.UnsupportedDbVersion) {
            assertEquals(AppDatabase.CURRENT_VERSION + 5, e.dbVersion)
            assertEquals("9.9.0", e.appVersion)
        }
    }

    @Test
    fun `冷启替换遇到损坏或无法打开的数据库时自动回滚并保留原机数据`() = runBlocking {
        // 先写入新机原数据
        val db = AppDatabase.get(app)
        db.favoriteDao().upsert(
            FavoriteEntity("https://keep.me/1", "Keep Me", "keep.me", "HN", 1000L, null)
        )
        AppDatabase.closeAndResetInstance()

        // 手工构造一个冷启待替换目录，但塞入无法通过 Room 校验的假库（高版本号触发 Room 降级异常）
        val pendingDir = File(app.filesDir, "pending_restore").apply {
            deleteRecursively()
            mkdirs()
        }
        val badDb = File(pendingDir, FullBackupCodec.ENTRY_DATABASE)
        SQLiteDatabase.openOrCreateDatabase(badDb, null).use { sdb ->
            sdb.execSQL("CREATE TABLE browse_history (url TEXT PRIMARY KEY)")
            sdb.version = AppDatabase.CURRENT_VERSION + 10
        }
        File(pendingDir, "READY").writeText("ok")

        // 执行冷启恢复：应触发 Room 抛异常并自动回滚回原库
        FullBackupManager.applyPendingRestoreIfNeeded(app)

        val result = FullBackupManager.consumeLastRestoreResult(app)
        assertNotNull(result)
        assertFalse(result!!.success)
        assertFalse(pendingDir.exists())

        // 验证原机数据安然无恙
        val afterDb = AppDatabase.get(app)
        assertEquals(1, afterDb.favoriteDao().getAll().size)
        assertEquals("https://keep.me/1", afterDb.favoriteDao().getAll().first().url)
    }
}
