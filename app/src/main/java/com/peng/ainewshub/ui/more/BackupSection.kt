package com.peng.ainewshub.ui.more

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.peng.ainewshub.R
import com.peng.ainewshub.data.CacheManager
import com.peng.ainewshub.data.backup.BackupAssetCounts
import com.peng.ainewshub.data.backup.BackupDocument
import com.peng.ainewshub.data.backup.BackupException
import com.peng.ainewshub.data.backup.BackupFileHelper
import com.peng.ainewshub.data.backup.BackupFormat
import com.peng.ainewshub.data.backup.BackupRepository
import com.peng.ainewshub.data.backup.BackupSelection
import com.peng.ainewshub.data.backup.FullBackupManager
import com.peng.ainewshub.data.backup.FullBackupManifest
import com.peng.ainewshub.data.backup.FullBackupProgress
import com.peng.ainewshub.ui.UiToasts
import com.peng.ainewshub.ui.components.AppActionButton
import com.peng.ainewshub.ui.components.AppActionButtonStyle
import com.peng.ainewshub.ui.components.AppBottomSheet
import com.peng.ainewshub.ui.components.AppDialog
import com.peng.ainewshub.ui.components.HairlineDivider
import com.peng.ainewshub.ui.components.SegmentedOptionRow
import com.peng.ainewshub.ui.components.SettingsRow
import com.peng.ainewshub.ui.theme.AppText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class PendingFullRestore(
    val uri: Uri,
    val manifest: FullBackupManifest
)

/**
 * 设置页「数据备份」区块：
 *  - 备份与导出：默认提供「完整备份 (.zip)」（打包 DB、离线正文与图片、阅读历史、搜索索引、偏好与翻译缓存，不含 API 密钥），
 *    同时保留轻量 JSON（多设备增量合并）与 Markdown 归档导出；
 *  - 导入恢复：单一入口自动按文件魔数识别 `.zip`（预览校验 → 暂存 → 自动重启冷启原子替换）或 `.json`（单事务增量合并）。
 */
@Composable
internal fun BackupSection(backupRepo: BackupRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val counts by backupRepo.observeAssetCounts()
        .collectAsStateWithLifecycle(initialValue = BackupAssetCounts())

    var showExportSheet by rememberSaveable { mutableStateOf(false) }
    var pendingImportDoc by remember { mutableStateOf<BackupDocument?>(null) }
    var pendingFullRestore by remember { mutableStateOf<PendingFullRestore?>(null) }
    var importing by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf<FullBackupProgress?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val outcome = runCatching {
                if (FullBackupManager.isZipBackupUri(context, uri)) {
                    val manifest = FullBackupManager.inspectArchiveUri(context, uri)
                    PendingFullRestore(uri = uri, manifest = manifest)
                } else {
                    withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openInputStream(uri)
                            ?: error("Cannot open input stream")
                        stream.use { backupRepo.parseBackupStream(it) }
                    }
                }
            }
            outcome.onSuccess { parsed ->
                when (parsed) {
                    is PendingFullRestore -> pendingFullRestore = parsed
                    is BackupDocument -> {
                        if (parsed.totalItems == 0 && parsed.favoriteGroups.isEmpty()) {
                            UiToasts.show(context.getString(R.string.backup_import_empty_file))
                        } else {
                            pendingImportDoc = parsed
                        }
                    }
                }
            }.onFailure { err ->
                UiToasts.show(mapBackupErrorMessage(context, err))
            }
        }
    }

    val exportSubtitle = if (counts.total > 0 || counts.snapshots > 0) {
        stringResource(
            R.string.settings_backup_export_subtitle,
            counts.readLater,
            counts.favorites,
            counts.excerpts,
            counts.snapshots
        )
    } else {
        stringResource(R.string.settings_backup_export_empty)
    }

    SettingsRow(
        title = stringResource(R.string.settings_backup_export_title),
        subtitle = exportSubtitle,
        onClick = { showExportSheet = true }
    )
    HairlineDivider(startIndent = 14.dp, endIndent = 14.dp)
    SettingsRow(
        title = stringResource(R.string.settings_backup_import_title),
        subtitle = stringResource(R.string.settings_backup_import_subtitle),
        onClick = {
            // 国产 ROM 文件管理器常把微信保存的 .zip/.json 标为 octet-stream，传 */* 避免灰掉不可选，由魔数与解码器校验
            runCatching { importLauncher.launch(arrayOf("*/*")) }
                .onFailure { UiToasts.show(context.getString(R.string.backup_import_error_failed)) }
        }
    )

    if (showExportSheet) {
        BackupExportSheet(
            counts = counts,
            backupRepo = backupRepo,
            onDismiss = { showExportSheet = false }
        )
    }

    pendingImportDoc?.let { doc ->
        BackupImportPreviewDialog(
            doc = doc,
            importing = importing,
            onConfirm = {
                if (importing) return@BackupImportPreviewDialog
                importing = true
                scope.launch {
                    val result = runCatching { backupRepo.importDocument(doc) }
                    importing = false
                    pendingImportDoc = null
                    result.onSuccess { summary ->
                        UiToasts.show(
                            context.getString(
                                R.string.backup_import_done,
                                summary.totalAdded,
                                summary.totalUpdated,
                                summary.totalSkipped
                            )
                        )
                    }.onFailure { err ->
                        UiToasts.show(mapBackupErrorMessage(context, err))
                    }
                }
            },
            onDismiss = { if (!importing) pendingImportDoc = null }
        )
    }

    pendingFullRestore?.let { pending ->
        FullBackupImportPreviewDialog(
            manifest = pending.manifest,
            importing = importing,
            progress = importProgress,
            onConfirm = { restorePrefs ->
                if (importing) return@FullBackupImportPreviewDialog
                importing = true
                importProgress = FullBackupProgress(FullBackupProgress.Stage.EXTRACTING)
                scope.launch {
                    val result = runCatching {
                        FullBackupManager.stageRestoreFromUri(
                            context = context,
                            uri = pending.uri,
                            restorePrefs = restorePrefs,
                            onProgress = { p -> importProgress = p }
                        )
                    }
                    result.onSuccess {
                        FullBackupManager.restartApp(context)
                    }.onFailure { err ->
                        importing = false
                        importProgress = null
                        pendingFullRestore = null
                        UiToasts.show(mapBackupErrorMessage(context, err))
                    }
                }
            },
            onDismiss = {
                if (!importing) {
                    pendingFullRestore = null
                    importProgress = null
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackupExportSheet(
    counts: BackupAssetCounts,
    backupRepo: BackupRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var formatOrdinal by rememberSaveable { mutableStateOf(BackupFormat.FULL_ARCHIVE.ordinal) }
    var includeTempReaderCache by rememberSaveable { mutableStateOf(true) }
    var includeReadLater by rememberSaveable { mutableStateOf(true) }
    var includeFavorites by rememberSaveable { mutableStateOf(true) }
    var includeExcerpts by rememberSaveable { mutableStateOf(true) }
    var includeAiSummaries by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<FullBackupProgress?>(null) }
    var localSummary by remember { mutableStateOf<FullBackupManager.LocalStorageSummary?>(null) }

    LaunchedEffect(Unit) {
        localSummary = runCatching { FullBackupManager.computeLocalSummary(context) }.getOrNull()
    }

    val format = BackupFormat.entries[formatOrdinal]
    val selection = BackupSelection(
        includeReadLater = includeReadLater,
        includeFavorites = includeFavorites,
        includeExcerpts = includeExcerpts,
        includeAiSummaries = includeAiSummaries
    )
    val selectedItemCount =
        (if (includeReadLater) counts.readLater else 0) +
            (if (includeFavorites) counts.favorites else 0) +
            (if (includeExcerpts) counts.excerpts else 0) +
            (if (includeAiSummaries) counts.aiSummaries else 0)
    val canExport = when (format) {
        BackupFormat.FULL_ARCHIVE -> !busy
        BackupFormat.JSON, BackupFormat.MARKDOWN -> !busy && selection.hasAny && selectedItemCount > 0
    }

    val appVersion = remember(context) { appVersionName(context) }
    val isEnglish = remember(context.resources.configuration) {
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        locale.language.startsWith("en", ignoreCase = true)
    }

    fun handleSaveTextUri(uri: Uri?, targetFormat: BackupFormat) {
        if (uri == null) return
        busy = true
        scope.launch {
            val result = runCatching {
                val content = buildExportContent(backupRepo, selection, targetFormat, appVersion, isEnglish)
                BackupFileHelper.writeTextToUri(context, uri, content).getOrThrow()
            }
            busy = false
            result.onSuccess {
                UiToasts.show(context.getString(R.string.backup_toast_saved))
                onDismiss()
            }.onFailure {
                UiToasts.show(context.getString(R.string.backup_toast_export_failed))
            }
        }
    }

    fun handleSaveFullZipUri(uri: Uri?) {
        if (uri == null) return
        busy = true
        progress = FullBackupProgress(FullBackupProgress.Stage.PREPARING)
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val out = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error("Cannot open output stream for uri: $uri")
                    out.use { stream ->
                        FullBackupManager.exportFullArchive(
                            context = context,
                            outputStream = stream,
                            appVersion = appVersion,
                            includeTempReaderCache = includeTempReaderCache,
                            onProgress = { p -> progress = p }
                        )
                    }
                }
            }
            busy = false
            progress = null
            result.onSuccess {
                UiToasts.show(context.getString(R.string.backup_toast_saved))
                onDismiss()
            }.onFailure {
                UiToasts.show(context.getString(R.string.backup_toast_export_failed))
            }
        }
    }

    val saveFullZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(BackupFileHelper.mimeTypeOf(BackupFormat.FULL_ARCHIVE))
    ) { uri -> handleSaveFullZipUri(uri) }

    val saveJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(BackupFileHelper.mimeTypeOf(BackupFormat.JSON))
    ) { uri -> handleSaveTextUri(uri, BackupFormat.JSON) }

    val saveMarkdownLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(BackupFileHelper.mimeTypeOf(BackupFormat.MARKDOWN))
    ) { uri -> handleSaveTextUri(uri, BackupFormat.MARKDOWN) }

    val formatOptions = listOf(
        stringResource(R.string.backup_format_full),
        stringResource(R.string.backup_format_json),
        stringResource(R.string.backup_format_markdown)
    )

    AppBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.backup_export_sheet_title),
                style = AppText.titleSection,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.backup_export_sheet_note),
                style = AppText.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.backup_export_format_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            SegmentedOptionRow(
                options = formatOptions,
                selectedIndex = formatOrdinal,
                onSelect = { if (!busy) formatOrdinal = it }
            )
            Text(
                text = stringResource(
                    when (format) {
                        BackupFormat.FULL_ARCHIVE -> R.string.backup_format_full_hint
                        BackupFormat.JSON -> R.string.backup_format_json_hint
                        BackupFormat.MARKDOWN -> R.string.backup_format_markdown_hint
                    }
                ),
                style = AppText.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )

            Spacer(Modifier.height(14.dp))
            if (format == BackupFormat.FULL_ARCHIVE) {
                val summary = localSummary
                if (summary != null) {
                    Text(
                        text = stringResource(
                            R.string.backup_full_summary_line,
                            CacheManager.formatSize(summary.totalEstimatedBytes),
                            summary.snapshotReadyCount
                        ),
                        style = AppText.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (summary.snapshotMissingImagesCount > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.backup_full_missing_images_hint,
                                    summary.snapshotMissingImagesCount
                                ),
                                style = AppText.caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    busy = true
                                    progress = FullBackupProgress(FullBackupProgress.Stage.BACKFILLING_IMAGES)
                                    scope.launch {
                                        val fetched = runCatching {
                                            FullBackupManager.backfillMissingSnapshotImages(context) { p ->
                                                progress = p
                                            }
                                        }.getOrDefault(0)
                                        localSummary = runCatching {
                                            FullBackupManager.computeLocalSummary(context)
                                        }.getOrNull()
                                        busy = false
                                        progress = null
                                        UiToasts.show(
                                            if (fetched > 0) {
                                                context.getString(R.string.backup_full_backfill_done, fetched)
                                            } else {
                                                context.getString(R.string.backup_full_backfill_none)
                                            }
                                        )
                                    }
                                }
                            ) {
                                Text(
                                    text = stringResource(R.string.backup_full_backfill_btn),
                                    style = AppText.caption
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                BackupModuleOptionRow(
                    checked = includeTempReaderCache,
                    onCheckedChange = { if (!busy) includeTempReaderCache = it },
                    title = stringResource(R.string.backup_full_include_temp_cache)
                )
            } else {
                Text(
                    text = stringResource(R.string.backup_export_content_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                BackupModuleOptionRow(
                    checked = includeReadLater,
                    onCheckedChange = { if (!busy) includeReadLater = it },
                    title = stringResource(R.string.backup_module_read_later, counts.readLater)
                )
                BackupModuleOptionRow(
                    checked = includeFavorites,
                    onCheckedChange = { if (!busy) includeFavorites = it },
                    title = stringResource(R.string.backup_module_favorites, counts.favorites)
                )
                BackupModuleOptionRow(
                    checked = includeExcerpts,
                    onCheckedChange = { if (!busy) includeExcerpts = it },
                    title = stringResource(R.string.backup_module_excerpts, counts.excerpts)
                )
                BackupModuleOptionRow(
                    checked = includeAiSummaries,
                    onCheckedChange = { if (!busy) includeAiSummaries = it },
                    title = stringResource(R.string.backup_module_ai_summaries, counts.aiSummaries)
                )
            }

            if (busy && progress != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                        text = formatProgressText(progress!!),
                        style = AppText.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (busy && progress == null) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                AppActionButton(
                    text = stringResource(R.string.backup_btn_save_local),
                    enabled = canExport,
                    onClick = {
                        if (format != BackupFormat.FULL_ARCHIVE && selectedItemCount <= 0) {
                            UiToasts.show(context.getString(R.string.backup_toast_nothing_selected))
                            return@AppActionButton
                        }
                        val fileName = BackupFileHelper.defaultFileName(format)
                        val launched = runCatching {
                            when (format) {
                                BackupFormat.FULL_ARCHIVE -> saveFullZipLauncher.launch(fileName)
                                BackupFormat.JSON -> saveJsonLauncher.launch(fileName)
                                BackupFormat.MARKDOWN -> saveMarkdownLauncher.launch(fileName)
                            }
                        }
                        if (launched.isFailure) {
                            UiToasts.show(context.getString(R.string.backup_toast_export_failed))
                        }
                    },
                    style = AppActionButtonStyle.Primary,
                    modifier = Modifier.weight(1f)
                )
                AppActionButton(
                    text = stringResource(R.string.backup_btn_share_file),
                    enabled = canExport,
                    onClick = {
                        if (format != BackupFormat.FULL_ARCHIVE && selectedItemCount <= 0) {
                            UiToasts.show(context.getString(R.string.backup_toast_nothing_selected))
                            return@AppActionButton
                        }
                        busy = true
                        if (format == BackupFormat.FULL_ARCHIVE) {
                            progress = FullBackupProgress(FullBackupProgress.Stage.PREPARING)
                        }
                        scope.launch {
                            val result = runCatching {
                                val fileName = BackupFileHelper.defaultFileName(format)
                                val mimeType = BackupFileHelper.mimeTypeOf(format)
                                val title = context.getString(R.string.backup_export_sheet_title)
                                if (format == BackupFormat.FULL_ARCHIVE) {
                                    val tempFile = BackupFileHelper.createTempExportFile(context, fileName)
                                    withContext(Dispatchers.IO) {
                                        tempFile.outputStream().use { stream ->
                                            FullBackupManager.exportFullArchive(
                                                context = context,
                                                outputStream = stream,
                                                appVersion = appVersion,
                                                includeTempReaderCache = includeTempReaderCache,
                                                onProgress = { p -> progress = p }
                                            )
                                        }
                                    }
                                    BackupFileHelper.shareExistingFile(
                                        context = context,
                                        file = tempFile,
                                        fileName = fileName,
                                        mimeType = mimeType,
                                        chooserTitle = title
                                    ).getOrThrow()
                                } else {
                                    val content = buildExportContent(
                                        backupRepo,
                                        selection,
                                        format,
                                        appVersion,
                                        isEnglish
                                    )
                                    BackupFileHelper.shareTextFile(
                                        context = context,
                                        fileName = fileName,
                                        mimeType = mimeType,
                                        content = content,
                                        chooserTitle = title
                                    ).getOrThrow()
                                }
                            }
                            busy = false
                            progress = null
                            result.onSuccess {
                                onDismiss()
                            }.onFailure {
                                UiToasts.show(context.getString(R.string.backup_toast_export_failed))
                            }
                        }
                    },
                    style = AppActionButtonStyle.Secondary,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun BackupModuleOptionRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 6.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun BackupImportPreviewDialog(
    doc: BackupDocument,
    importing: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val exportedAtText = remember(doc.exportedAt) { formatTimestamp(doc.exportedAt) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.backup_import_preview_title),
        confirmText = stringResource(R.string.backup_import_confirm),
        onConfirm = onConfirm,
        confirmEnabled = !importing,
        dismissText = stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        Text(
            text = stringResource(R.string.backup_import_preview_time, exportedAtText),
            style = AppText.body,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(
                R.string.backup_import_preview_counts,
                doc.readLater.size,
                doc.favorites.size,
                doc.favoriteGroups.size,
                doc.excerpts.size,
                doc.aiSummaries.size
            ),
            style = AppText.body,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.backup_import_preview_note),
            style = AppText.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (importing) {
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = stringResource(R.string.common_loading),
                    style = AppText.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FullBackupImportPreviewDialog(
    manifest: FullBackupManifest,
    importing: Boolean,
    progress: FullBackupProgress?,
    onConfirm: (restorePrefs: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val exportedAtText = remember(manifest.exportedAt) { formatTimestamp(manifest.exportedAt) }
    var restorePrefs by rememberSaveable { mutableStateOf(manifest.hasPrefs) }

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.backup_full_import_title),
        confirmText = stringResource(R.string.backup_full_import_confirm),
        onConfirm = { onConfirm(restorePrefs) },
        confirmEnabled = !importing,
        dismissText = stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        Text(
            text = stringResource(R.string.backup_import_preview_time, exportedAtText),
            style = AppText.body,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (manifest.appVersion.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.backup_full_import_source,
                    manifest.appVersion,
                    manifest.dbVersion
                ),
                style = AppText.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(
                R.string.backup_full_import_assets,
                manifest.readLaterCount,
                manifest.favoritesCount,
                manifest.favoriteGroupsCount,
                manifest.excerptsCount,
                manifest.aiSummariesCount
            ),
            style = AppText.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(
                R.string.backup_full_import_offline,
                manifest.snapshotsCount,
                manifest.snapshotImageCount,
                manifest.browseHistoryCount,
                manifest.searchItemsCount
            ),
            style = AppText.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (manifest.hasPrefs) {
            Spacer(Modifier.height(8.dp))
            BackupModuleOptionRow(
                checked = restorePrefs,
                onCheckedChange = { if (!importing) restorePrefs = it },
                title = stringResource(R.string.backup_full_import_restore_prefs)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.backup_full_import_warning),
            style = AppText.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
        if (importing) {
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = progress?.let { formatProgressText(it) }
                        ?: stringResource(R.string.common_loading),
                    style = AppText.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun formatProgressText(p: FullBackupProgress): String = when (p.stage) {
    FullBackupProgress.Stage.PREPARING -> stringResource(R.string.backup_progress_preparing)
    FullBackupProgress.Stage.PACKING_DB -> stringResource(R.string.backup_progress_packing_db)
    FullBackupProgress.Stage.PACKING_IMAGES -> stringResource(
        R.string.backup_progress_packing_images,
        p.current,
        p.total
    )
    FullBackupProgress.Stage.BACKFILLING_IMAGES -> stringResource(
        R.string.backup_progress_backfilling,
        p.current,
        p.total
    )
    FullBackupProgress.Stage.EXTRACTING -> stringResource(R.string.backup_progress_extracting, p.current)
    FullBackupProgress.Stage.VERIFYING_DB -> stringResource(R.string.backup_progress_verifying_db)
}

private fun mapBackupErrorMessage(context: Context, err: Throwable): String = when (err) {
    is BackupException.FileTooLarge ->
        context.getString(R.string.backup_import_error_too_large)
    is BackupException.UnsupportedDbVersion ->
        context.getString(
            R.string.backup_import_error_db_version,
            err.appVersion.ifBlank { "-" },
            err.dbVersion
        )
    is BackupException.UnsupportedSchemaVersion ->
        context.getString(R.string.backup_import_error_version, err.version)
    is BackupException.CorruptedDatabase ->
        context.getString(R.string.backup_import_error_corrupted)
    is BackupException.InsufficientStorage ->
        context.getString(R.string.backup_import_error_storage)
    is BackupException.InvalidFormat ->
        context.getString(R.string.backup_import_error_invalid)
    else ->
        context.getString(R.string.backup_import_error_failed)
}

private fun formatTimestamp(ms: Long): String = if (ms > 0L) {
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
} else {
    "-"
}

private suspend fun buildExportContent(
    backupRepo: BackupRepository,
    selection: BackupSelection,
    format: BackupFormat,
    appVersion: String,
    isEnglish: Boolean
): String = when (format) {
    BackupFormat.JSON -> backupRepo.exportJson(selection = selection, appVersion = appVersion)
    BackupFormat.MARKDOWN -> backupRepo.exportMarkdown(
        selection = selection,
        appVersion = appVersion,
        isEnglish = isEnglish
    )
    BackupFormat.FULL_ARCHIVE -> error("Full archive uses streaming export")
}

private fun appVersionName(context: Context): String = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
}.getOrDefault("")
