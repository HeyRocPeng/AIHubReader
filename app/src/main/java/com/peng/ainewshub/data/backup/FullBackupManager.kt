package com.peng.ainewshub.data.backup

import android.app.Application
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Process
import android.os.StatFs
import com.peng.ainewshub.data.db.AppDatabase
import com.peng.ainewshub.data.prefs.AiConfigStore
import com.peng.ainewshub.data.prefs.AiReasoningEffort
import com.peng.ainewshub.data.prefs.AiUsageStore
import com.peng.ainewshub.data.prefs.AppLanguage
import com.peng.ainewshub.data.prefs.FontScale
import com.peng.ainewshub.data.prefs.SettingsStore
import com.peng.ainewshub.data.prefs.ThemeMode
import com.peng.ainewshub.data.repo.SnapshotImageStore
import com.peng.ainewshub.data.repo.TRANSLATION_CACHE_FILE
import com.peng.ainewshub.data.repo.TranslationRepository
import com.peng.ainewshub.ui.i18n.AppLocale
import com.peng.ainewshub.ui.webview.ReaderArticleCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlin.system.exitProcess

/**
 * 完整换机备份与冷启原子恢复管理器。
 *
 * 导出流程（零停库）：
 *  1. 刷盘 [TranslationRepository] 内存缓存；
 *  2. 调用 [AppDatabase.exportConsistentCopy] 导出无 WAL 依赖的单文件一致性 `.db`；
 *  3. 读取非敏感偏好（刻意排除 `ai_prefs.api_key`）；
 *  4. 流式打包 `ainewshub.db` + 离线图片（`snapshot_images/` + 可选 `reader_cache_images/`）+
 *     14 天阅读缓存（`reader_cache/`）+ 偏好 + 翻译缓存为 `.zip`。
 *
 * 恢复流程（暂存 + 冷启前原子替换 + 失败自动回滚）：
 *  1. [inspectArchiveUri] 毫秒级预览 `manifest.json`，若 `dbVersion > AppDatabase.CURRENT_VERSION` 直接拒绝；
 *  2. [stageRestoreFromUri] 检查可用磁盘空间 → 解压至临时目录 → 用只读 SQLite 校验魔数、`PRAGMA user_version`
 *     与 `PRAGMA quick_check` → 原子切入 `filesDir/pending_restore/` 并打 `READY` 标记；
 *  3. [restartApp] 冷重启进程；
 *  4. [applyPendingRestoreIfNeeded] 在 `App.onCreate()` 最早阶段（任何 `AppDatabase.get()` 之前）执行：
 *     把现有 DB 移至回滚区 → 换入新 DB → 立即触发 Room 打开完成 `identity_hash` 校验与跨版本 Migration；
 *     成功则同步替换离线图片、阅读缓存、翻译缓存与非敏感偏好；任何异常则立即回滚原库，确保绝不陷入启动崩溃循环。
 */
object FullBackupManager {

    private const val PENDING_RESTORE_DIR = "pending_restore"
    private const val PENDING_RESTORE_TMP_DIR = "pending_restore_tmp"
    private const val ROLLBACK_DIR = "restore_rollback"
    private const val READY_FLAG_FILE = "READY"
    private const val OPTIONS_FILE = "restore_options.json"
    private const val LAST_RESULT_FILE = "last_restore_result.json"
    private const val MIN_FREE_SPACE_BYTES = 64L * 1024L * 1024L

    private val SQLITE_HEADER_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    /** 完整备份前汇总本机数据规模（供设置页导出弹层展示）。 */
    data class LocalStorageSummary(
        val dbBytes: Long = 0L,
        val snapshotReadyCount: Int = 0,
        val snapshotMissingImagesCount: Int = 0,
        val snapshotImageBytes: Long = 0L,
        val readerCacheBytes: Long = 0L,
        val readerCacheImageBytes: Long = 0L,
        val translationCacheBytes: Long = 0L
    ) {
        val totalEstimatedBytes: Long
            get() = dbBytes + snapshotImageBytes + readerCacheBytes + readerCacheImageBytes + translationCacheBytes
    }

    /** 统计本机完整备份预估体积与缺失离线图片的永久存档篇数。 */
    suspend fun computeLocalSummary(context: Context): LocalStorageSummary = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val db = AppDatabase.get(app)
        val imageStore = SnapshotImageStore.get(app)

        val dbFile = app.getDatabasePath(AppDatabase.DB_NAME)
        val dbWal = File(dbFile.path + "-wal")
        val dbBytes = (if (dbFile.isFile) dbFile.length() else 0L) +
            (if (dbWal.isFile) dbWal.length() else 0L)

        val readyUrls = db.articleSnapshotDao().getReadyCleanUrls()
        var missingImages = 0
        for (cleanUrl in readyUrls) {
            if (!imageStore.hasPermanentImages(cleanUrl)) {
                missingImages++
            }
        }
        val permanentStats = imageStore.permanentStats()
        val tempStats = imageStore.tempStats()
        val readerCacheBytes = dirSize(File(app.cacheDir, ReaderArticleCache.CACHE_DIR_NAME))
        val transFile = File(app.cacheDir, TRANSLATION_CACHE_FILE)
        val transBytes = if (transFile.isFile) transFile.length() else 0L

        LocalStorageSummary(
            dbBytes = dbBytes,
            snapshotReadyCount = readyUrls.size,
            snapshotMissingImagesCount = missingImages,
            snapshotImageBytes = permanentStats.totalBytes,
            readerCacheBytes = readerCacheBytes,
            readerCacheImageBytes = tempStats.totalBytes,
            translationCacheBytes = transBytes
        )
    }

    /**
     * 为存量尚无离线图片的永久存档文章补抓离线图片（逐篇点查，绝不批量加载 `contentHtml` 防 CursorWindow 溢出）。
     * @return 本次新拉取成功的图片总张数
     */
    suspend fun backfillMissingSnapshotImages(
        context: Context,
        onProgress: (FullBackupProgress) -> Unit = {}
    ): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val snapshotDao = AppDatabase.get(app).articleSnapshotDao()
        val imageStore = SnapshotImageStore.get(app)

        val missingCleanUrls = snapshotDao.getReadyCleanUrls()
            .filter { !imageStore.hasPermanentImages(it) }
        if (missingCleanUrls.isEmpty()) return@withContext 0

        var totalFetched = 0
        missingCleanUrls.forEachIndexed { idx, cleanUrl ->
            onProgress(
                FullBackupProgress(
                    stage = FullBackupProgress.Stage.BACKFILLING_IMAGES,
                    current = idx + 1,
                    total = missingCleanUrls.size
                )
            )
            val entity = snapshotDao.getReady(cleanUrl) ?: return@forEachIndexed
            if (entity.contentHtml.isBlank()) return@forEachIndexed
            val targetUrl = entity.url.ifBlank { entity.cleanUrl }
            totalFetched += runCatching {
                imageStore.fetchArticleImages(targetUrl, entity.contentHtml, permanent = true)
            }.getOrDefault(0)
        }
        totalFetched
    }

    /**
     * 流式导出完整换机备份（`.zip`）到指定 [outputStream]。
     *
     * @param includeTempReaderCache 是否一并打包 14 天临时阅读正文与图片缓存（默认 true）
     */
    suspend fun exportFullArchive(
        context: Context,
        outputStream: OutputStream,
        appVersion: String = "",
        includeTempReaderCache: Boolean = true,
        onProgress: (FullBackupProgress) -> Unit = {}
    ): FullBackupManifest = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        onProgress(FullBackupProgress(FullBackupProgress.Stage.PREPARING))

        // 先将内存中的翻译缓存落盘，避免最近几秒内翻译的条目丢失
        runCatching { TranslationRepository.get(app).flush() }

        val db = AppDatabase.get(app)
        val imageStore = SnapshotImageStore.get(app)
        val settingsStore = SettingsStore(app)
        val aiConfigStore = AiConfigStore(app)
        val aiUsageStore = AiUsageStore(app)

        val displaySnap = settingsStore.exportSnapshot()
        val aiSnap = aiConfigStore.exportNonSecretSnapshot()
        val usageRaw = aiUsageStore.exportRawJson()
        val prefsPayload = FullBackupPrefsPayload(
            themeMode = displaySnap.themeMode.name,
            fontScale = displaySnap.fontScale.name,
            language = displaySnap.language.name,
            sourceOrder = displaySnap.sourceOrder,
            searchHistory = displaySnap.searchHistory,
            summarySeen = displaySnap.summarySeen,
            onboardingDone = displaySnap.onboardingDone,
            clipboardLinkDetect = displaySnap.clipboardLinkDetect,
            autoReaderHosts = displaySnap.autoReaderHosts,
            translateEnabled = aiSnap.translateEnabled,
            summaryEnabled = aiSnap.summaryEnabled,
            summaryThinkingEnabled = aiSnap.summaryThinkingEnabled,
            summaryReasoningEffort = aiSnap.summaryReasoningEffort.name,
            aiUsageJson = usageRaw
        )

        val readerCacheDir = if (includeTempReaderCache) {
            File(app.cacheDir, ReaderArticleCache.CACHE_DIR_NAME)
        } else {
            null
        }
        val readerCacheImagesDir = if (includeTempReaderCache) imageStore.tempDir else null
        val translationsFile = File(app.cacheDir, TRANSLATION_CACHE_FILE).takeIf { it.isFile && it.length() > 0L }

        val permImgStats = imageStore.permanentStats()
        val tempImgStats = if (includeTempReaderCache) imageStore.tempStats() else SnapshotImageStore.StorageStats()
        val readerCacheCount = readerCacheDir?.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.size ?: 0

        val manifest = FullBackupManifest(
            app = BackupDocument.APP_ID,
            formatVersion = FullBackupManifest.CURRENT_FORMAT_VERSION,
            appVersion = appVersion,
            dbVersion = AppDatabase.CURRENT_VERSION,
            exportedAt = System.currentTimeMillis(),
            readLaterCount = db.readLaterDao().getAll().size,
            favoritesCount = db.favoriteDao().getAll().size,
            favoriteGroupsCount = db.favoriteDao().getGroups().size,
            excerptsCount = db.articleExcerptDao().getAll().size,
            aiSummariesCount = db.articleSummaryDao().getAll().size,
            snapshotsCount = db.articleSnapshotDao().countReady(),
            browseHistoryCount = db.browseHistoryDao().count(),
            searchItemsCount = db.searchItemDao().count(),
            snapshotImageCount = permImgStats.imageCount,
            readerCacheCount = readerCacheCount,
            readerCacheImageCount = tempImgStats.imageCount,
            hasPrefs = true,
            hasTranslations = translationsFile != null,
            hasReaderCache = includeTempReaderCache && (readerCacheCount > 0 || tempImgStats.imageCount > 0)
        )

        val tmpDir = File(app.cacheDir, "exports/tmp_db_export").apply { mkdirs() }
        val tmpDb = File(tmpDir, "ainewshub-${System.currentTimeMillis()}.db")
        try {
            onProgress(FullBackupProgress(FullBackupProgress.Stage.PACKING_DB))
            db.exportConsistentCopy(app, tmpDb)
            FullBackupCodec.writeArchive(
                outputStream = outputStream,
                manifest = manifest,
                dbFile = tmpDb,
                prefs = prefsPayload,
                translationsFile = translationsFile,
                snapshotImagesDir = imageStore.permanentDir,
                readerCacheDir = readerCacheDir,
                readerCacheImagesDir = readerCacheImagesDir,
                onProgress = onProgress
            )
            manifest
        } finally {
            runCatching { tmpDb.delete() }
        }
    }

    /** 检查 Uri 指向的文件是否为完整 ZIP 备份包（读取前 4 字节魔数）。 */
    suspend fun isZipBackupUri(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val header = ByteArray(4)
        val read = context.contentResolver.openInputStream(uri)?.use { it.read(header) } ?: 0
        read >= 4 && FullBackupCodec.isZipMagic(header)
    }

    /**
     * 预览 ZIP 备份包清单元信息，并在预览期直接拦截 `dbVersion > AppDatabase.CURRENT_VERSION` 的不兼容高版本备份。
     */
    suspend fun inspectArchiveUri(context: Context, uri: Uri): FullBackupManifest = withContext(Dispatchers.IO) {
        val manifest = context.contentResolver.openInputStream(uri)?.use { stream ->
            FullBackupCodec.peekManifest(stream)
        } ?: throw BackupException.InvalidFormat("Cannot open archive stream")
        if (manifest.dbVersion > AppDatabase.CURRENT_VERSION) {
            throw BackupException.UnsupportedDbVersion(manifest.dbVersion, manifest.appVersion)
        }
        manifest
    }

    /**
     * 将 ZIP 完整备份解压至暂存目录、完成 SQLite 真实版本号与完整性校验，并打 `READY` 标记等待重启替换。
     */
    suspend fun stageRestoreFromUri(
        context: Context,
        uri: Uri,
        restorePrefs: Boolean = true,
        onProgress: (FullBackupProgress) -> Unit = {}
    ): FullBackupManifest = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val available = availableInternalBytes(app)
        if (available < MIN_FREE_SPACE_BYTES) {
            throw BackupException.InsufficientStorage(MIN_FREE_SPACE_BYTES, available)
        }

        val tmpStaging = File(app.filesDir, PENDING_RESTORE_TMP_DIR)
        val finalPending = File(app.filesDir, PENDING_RESTORE_DIR)
        try {
            val manifest = app.contentResolver.openInputStream(uri)?.use { stream ->
                FullBackupCodec.extractArchiveToStaging(
                    inputStream = stream,
                    stagingDir = tmpStaging,
                    onProgress = onProgress
                )
            } ?: throw BackupException.InvalidFormat("Cannot open archive stream")

            // 校验真实 SQLite 文件（不轻信 manifest.json）
            onProgress(FullBackupProgress(FullBackupProgress.Stage.VERIFYING_DB))
            val dbFile = File(tmpStaging, FullBackupCodec.ENTRY_DATABASE)
            verifySqliteBackupFile(dbFile, manifest.appVersion)

            // 写入恢复选项（冷启替换阶段读取）
            val optionsJson = JSONObject().apply {
                put("restorePrefs", restorePrefs)
                put("appVersion", manifest.appVersion)
                put("dbVersion", manifest.dbVersion)
            }.toString()
            File(tmpStaging, OPTIONS_FILE).writeText(optionsJson, Charsets.UTF_8)

            // 原子切换至 pending_restore/ 并落 READY 标记
            if (finalPending.exists()) finalPending.deleteRecursively()
            if (!tmpStaging.renameTo(finalPending)) {
                tmpStaging.copyRecursively(finalPending, overwrite = true)
                tmpStaging.deleteRecursively()
            }
            File(finalPending, READY_FLAG_FILE).writeText("ok", Charsets.UTF_8)
            manifest
        } catch (e: Throwable) {
            runCatching { tmpStaging.deleteRecursively() }
            throw e
        }
    }

    /**
     * 冷启动最早阶段执行（`App.onCreate()` 内、任何 `AppDatabase.get()` 之前）：
     * 若存在 `pending_restore/READY`，则原子替换数据库并立即触发 Room Migration + Schema 校验；
     * 任何异常自动回滚原库，保证绝不导致启动崩溃循环。
     */
    fun applyPendingRestoreIfNeeded(application: Application) {
        val pendingDir = File(application.filesDir, PENDING_RESTORE_DIR)
        val readyFlag = File(pendingDir, READY_FLAG_FILE)
        if (!readyFlag.isFile) {
            // 清理半截未就绪的残余目录
            if (pendingDir.exists()) runCatching { pendingDir.deleteRecursively() }
            return
        }

        val pendingDb = File(pendingDir, FullBackupCodec.ENTRY_DATABASE)
        if (!pendingDb.isFile || pendingDb.length() <= 0L) {
            runCatching { pendingDir.deleteRecursively() }
            writeRestoreResult(application, FullRestoreResult(false, "Missing database file"))
            return
        }

        val rollbackDir = File(application.filesDir, ROLLBACK_DIR)
        val rollbackDbDir = File(rollbackDir, "db")
        val targetDb = application.getDatabasePath(AppDatabase.DB_NAME)
        val targetWal = File(targetDb.path + "-wal")
        val targetShm = File(targetDb.path + "-shm")

        try {
            if (rollbackDir.exists()) rollbackDir.deleteRecursively()
            rollbackDbDir.mkdirs()

            // 1. 备份当前原库文件，确保后续 Migration 失败可无损回滚
            backupDbFiles(targetDb, targetWal, targetShm, rollbackDbDir)

            // 2. 替换新库（删掉旧 WAL/SHM，避免残留日志污染新库）
            targetDb.parentFile?.mkdirs()
            runCatching { targetDb.delete() }
            runCatching { targetWal.delete() }
            runCatching { targetShm.delete() }
            moveOrCopyFile(pendingDb, targetDb)

            // 3. 立即主动打开 Room，强迫当场完成 identity_hash 校验与跨版本 Migration（切勿 close writableDatabase）
            AppDatabase.closeAndResetInstance()
            val dbCheck = runCatching {
                val roomDb = AppDatabase.get(application)
                val writable = roomDb.openHelper.writableDatabase
                writable.query("SELECT 1").use { it.moveToFirst() }
            }
            if (dbCheck.isFailure) {
                // 回滚原库，保障 App 正常进入
                AppDatabase.closeAndResetInstance()
                runCatching { targetDb.delete() }
                runCatching { targetWal.delete() }
                runCatching { targetShm.delete() }
                restoreDbFiles(rollbackDbDir, targetDb, targetWal, targetShm)
                val reason = dbCheck.exceptionOrNull()?.message.orEmpty().take(120)
                writeRestoreResult(application, FullRestoreResult(false, reason))
                return
            }

            // 4. 数据库校验 & 升级成功，替换离线图片、临时阅读缓存与翻译缓存
            val imageStore = SnapshotImageStore.get(application)
            replaceDirectory(
                source = File(pendingDir, FullBackupCodec.PREFIX_SNAPSHOT_IMAGES.trimEnd('/')),
                target = imageStore.permanentDir
            )
            replaceDirectory(
                source = File(pendingDir, FullBackupCodec.PREFIX_READER_CACHE.trimEnd('/')),
                target = File(application.cacheDir, ReaderArticleCache.CACHE_DIR_NAME),
                clearIfSourceMissing = false
            )
            replaceDirectory(
                source = File(pendingDir, FullBackupCodec.PREFIX_READER_CACHE_IMAGES.trimEnd('/')),
                target = imageStore.tempDir,
                clearIfSourceMissing = false
            )
            val pendingTrans = File(pendingDir, FullBackupCodec.ENTRY_TRANSLATIONS)
            if (pendingTrans.isFile && pendingTrans.length() > 0L) {
                val targetTrans = File(application.cacheDir, TRANSLATION_CACHE_FILE)
                targetTrans.parentFile?.mkdirs()
                moveOrCopyFile(pendingTrans, targetTrans)
            }

            // 5. 恢复非敏感偏好（绝不触碰 api_key）
            val restorePrefs = runCatching {
                val optFile = File(pendingDir, OPTIONS_FILE)
                if (optFile.isFile) JSONObject(optFile.readText(Charsets.UTF_8)).optBoolean("restorePrefs", true)
                else true
            }.getOrDefault(true)
            val pendingPrefsFile = File(pendingDir, FullBackupCodec.ENTRY_PREFS)
            if (restorePrefs && pendingPrefsFile.isFile) {
                runCatching {
                    val payload = FullBackupCodec.decodePrefs(pendingPrefsFile.readText(Charsets.UTF_8))
                    applyPrefsBlocking(application, payload)
                }
            }

            writeRestoreResult(application, FullRestoreResult(true))
        } catch (t: Throwable) {
            AppDatabase.closeAndResetInstance()
            runCatching {
                targetDb.delete()
                targetWal.delete()
                targetShm.delete()
                restoreDbFiles(rollbackDbDir, targetDb, targetWal, targetShm)
            }
            writeRestoreResult(application, FullRestoreResult(false, t.message.orEmpty().take(120)))
        } finally {
            runCatching { pendingDir.deleteRecursively() }
            runCatching { rollbackDir.deleteRecursively() }
        }
    }

    /** 消费一次冷启动恢复结果（供 MainActivity 展示一次性 Toast，读取后立即删除）。 */
    fun consumeLastRestoreResult(context: Context): FullRestoreResult? {
        val f = File(context.applicationContext.filesDir, LAST_RESULT_FILE)
        if (!f.isFile) return null
        return runCatching {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            FullRestoreResult(
                success = obj.optBoolean("success", false),
                detail = obj.optString("detail", "")
            )
        }.getOrNull().also {
            runCatching { f.delete() }
        }
    }

    /** 拉起冷重启，确保所有 Room 单例、DAO 与内存缓存以新数据全新初始化。 */
    fun restartApp(context: Context) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (launchIntent != null) {
            val restartIntent = Intent.makeRestartActivityTask(launchIntent.component)
            restartIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            context.startActivity(restartIntent)
        }
        Process.killProcess(Process.myPid())
        exitProcess(0)
    }

    private fun verifySqliteBackupFile(dbFile: File, manifestAppVersion: String) {
        if (!dbFile.isFile || dbFile.length() < SQLITE_HEADER_MAGIC.size) {
            throw BackupException.CorruptedDatabase("Database file too small or missing")
        }
        val header = ByteArray(SQLITE_HEADER_MAGIC.size)
        dbFile.inputStream().use { it.read(header) }
        if (!header.contentEquals(SQLITE_HEADER_MAGIC)) {
            throw BackupException.CorruptedDatabase("Invalid SQLite file header")
        }

        val sqlDb = try {
            SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        } catch (e: Exception) {
            throw BackupException.CorruptedDatabase("Cannot open SQLite file: ${e.message}")
        }
        sqlDb.use { db ->
            val userVersion = db.rawQuery("PRAGMA user_version", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else -1
            }
            if (userVersion < 1) {
                throw BackupException.CorruptedDatabase("Invalid SQLite user_version: $userVersion")
            }
            if (userVersion > AppDatabase.CURRENT_VERSION) {
                throw BackupException.UnsupportedDbVersion(userVersion, manifestAppVersion)
            }

            val checkResult = db.rawQuery("PRAGMA quick_check", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            }
            if (!checkResult.equals("ok", ignoreCase = true)) {
                throw BackupException.CorruptedDatabase("PRAGMA quick_check failed: $checkResult")
            }

            // 确认至少存在核心表之一（browse_history 自 v1 起一直存在）
            val hasCoreTable = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='browse_history' LIMIT 1",
                null
            ).use { it.moveToFirst() }
            if (!hasCoreTable) {
                throw BackupException.CorruptedDatabase("Missing core table browse_history")
            }
        }
    }

    private fun applyPrefsBlocking(context: Context, payload: FullBackupPrefsPayload) = runBlocking {
        val settingsStore = SettingsStore(context)
        val aiConfigStore = AiConfigStore(context)
        val aiUsageStore = AiUsageStore(context)

        settingsStore.restoreSnapshot(
            SettingsStore.BackupSnapshot(
                themeMode = runCatching { ThemeMode.valueOf(payload.themeMode) }.getOrDefault(ThemeMode.System),
                fontScale = runCatching { FontScale.valueOf(payload.fontScale) }.getOrDefault(FontScale.Standard),
                language = runCatching { AppLanguage.valueOf(payload.language) }.getOrDefault(AppLanguage.SYSTEM),
                sourceOrder = payload.sourceOrder,
                searchHistory = payload.searchHistory,
                summarySeen = payload.summarySeen,
                onboardingDone = true,
                clipboardLinkDetect = payload.clipboardLinkDetect,
                autoReaderHosts = payload.autoReaderHosts
            )
        )
        aiConfigStore.restoreNonSecretSnapshot(
            AiConfigStore.NonSecretSnapshot(
                translateEnabled = payload.translateEnabled,
                summaryEnabled = payload.summaryEnabled,
                summaryThinkingEnabled = payload.summaryThinkingEnabled,
                summaryReasoningEffort = AiReasoningEffort.entries
                    .firstOrNull { it.name == payload.summaryReasoningEffort }
                    ?: AiReasoningEffort.DEFAULT
            )
        )
        if (payload.aiUsageJson.isNotBlank()) {
            aiUsageStore.restoreRawJson(payload.aiUsageJson)
        }
        AppLocale.invalidateCache()
    }

    private fun backupDbFiles(db: File, wal: File, shm: File, backupDir: File) {
        if (db.isFile) db.copyTo(File(backupDir, db.name), overwrite = true)
        if (wal.isFile) wal.copyTo(File(backupDir, wal.name), overwrite = true)
        if (shm.isFile) shm.copyTo(File(backupDir, shm.name), overwrite = true)
    }

    private fun restoreDbFiles(backupDir: File, db: File, wal: File, shm: File) {
        val bDb = File(backupDir, db.name)
        val bWal = File(backupDir, wal.name)
        val bShm = File(backupDir, shm.name)
        if (bDb.isFile) bDb.copyTo(db, overwrite = true)
        if (bWal.isFile) bWal.copyTo(wal, overwrite = true)
        if (bShm.isFile) bShm.copyTo(shm, overwrite = true)
    }

    private fun replaceDirectory(source: File, target: File, clearIfSourceMissing: Boolean = true) {
        if (!source.isDirectory) {
            if (clearIfSourceMissing && target.exists()) {
                runCatching { target.deleteRecursively() }
            }
            return
        }
        val oldBackup = File(target.parentFile, "${target.name}.old_restore")
        if (oldBackup.exists()) runCatching { oldBackup.deleteRecursively() }
        target.parentFile?.mkdirs()
        if (target.exists()) {
            if (!target.renameTo(oldBackup)) {
                runCatching { target.deleteRecursively() }
            }
        }
        if (!source.renameTo(target)) {
            source.copyRecursively(target, overwrite = true)
            runCatching { source.deleteRecursively() }
        }
        if (oldBackup.exists()) runCatching { oldBackup.deleteRecursively() }
    }

    private fun moveOrCopyFile(source: File, target: File) {
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            runCatching { source.delete() }
        }
    }

    private fun writeRestoreResult(context: Context, result: FullRestoreResult) {
        runCatching {
            val obj = JSONObject().apply {
                put("success", result.success)
                if (result.detail.isNotBlank()) put("detail", result.detail)
            }
            File(context.applicationContext.filesDir, LAST_RESULT_FILE)
                .writeText(obj.toString(), Charsets.UTF_8)
        }
    }

    private fun availableInternalBytes(context: Context): Long {
        val usable = runCatching { context.filesDir.usableSpace }.getOrDefault(0L)
        if (usable > 0L) return usable
        val statFs = runCatching { StatFs(context.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
        return if (statFs > 0L) statFs else Long.MAX_VALUE
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
