/** Adapted from Convx grouped settings and BottomSheetPage, (C) 2026, GPL-3.0; see NOTICE. */
package app.lusound.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lusound.library.FolderHealth
import app.lusound.library.LibraryViewModel
import app.lusound.library.presetInitialUri
import app.lusound.library.treeRecoveryInitialUri

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FolderSettings(library: LibraryViewModel, importFolder: (Uri?) -> Unit, removed: (String) -> Unit) {
    val folderStates by library.folderStates.collectAsStateWithLifecycle()
    val sourceHints by library.sourceHints.collectAsStateWithLifecycle()
    val scanning by library.folderScanning.collectAsStateWithLifecycle()
    val status by library.folderStatus.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<String?>(null) }

    ConvxSettingsAction(Icons.Rounded.FolderOpen, "添加音乐文件夹", "settings_import_folder", !scanning) {
        importFolder(null)
    }
    ConvxSettingsBody {
        Text(
            "扫描已授权目录及子目录，文件保留在原位置；回到应用时及后台定期自动更新（受 Android 系统限制，不绕过 Android/data 私有目录）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("folder_scanning"))
        status?.let { Text(it, Modifier.testTag("folder_status"), color = MaterialTheme.colorScheme.onSurfaceVariant) }

        val activeOrFailedCount = folderStates.count { it.health != FolderHealth.PERMISSION_EXPIRED }
        if (activeOrFailedCount > 1) {
            TextButton({ library.rescanAllFolders() }, Modifier.testTag("rescan_all_folders"), enabled = !scanning) {
                Text("全部重新扫描")
            }
        }

        folderStates.forEach { folder ->
            ConvxSettingsDivider()
            Column(Modifier.fillMaxWidth().testTag("folder_${folder.treeUri}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(folder.displayPath, style = MaterialTheme.typography.titleSmall)
                val summary = buildString {
                    append("${folder.trackCount} 首音频")
                    if (folder.unsupportedCount > 0) {
                        append(" · 不支持的加密文件 ${folder.unsupportedCount} 个")
                        if (folder.unsupportedSample.isNotEmpty()) {
                            append("（${folder.unsupportedSample.joinToString("、")}）")
                        }
                    }
                }
                Text(
                    summary,
                    Modifier.testTag("folder_summary_${folder.treeUri}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when (folder.health) {
                    FolderHealth.PERMISSION_EXPIRED -> {
                        Text(
                            "读取权限已失效，原有曲目已保留",
                            Modifier.testTag("folder_expired_${folder.treeUri}"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    FolderHealth.SCAN_FAILED -> {
                        Text(
                            "上次扫描失败（已保留原有曲目）：${folder.lastError.orEmpty()}",
                            Modifier.testTag("folder_error_${folder.treeUri}"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    FolderHealth.ACTIVE -> Unit
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (folder.health == FolderHealth.PERMISSION_EXPIRED) {
                        TextButton(
                            { importFolder(treeRecoveryInitialUri(folder.treeUri)) },
                            Modifier.testTag("reauthorize_${folder.treeUri}"),
                            enabled = !scanning,
                        ) { Text("重新授权") }
                    } else {
                        TextButton(
                            { library.rescanFolder(folder.treeUri) },
                            Modifier.testTag("rescan_${folder.treeUri}"),
                            enabled = !scanning,
                        ) { Text("重新扫描") }
                    }
                    TextButton(
                        { removing = folder.treeUri },
                        Modifier.testTag("remove_${folder.treeUri}"),
                        enabled = !scanning,
                    ) { Text("移除") }
                }
            }
        }

        ConvxSettingsDivider()
        Column(Modifier.fillMaxWidth().testTag("folder_source_guide"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("常见音乐目录引导", style = MaterialTheme.typography.titleSmall)
            sourceHints.forEach { hint ->
                val badge = when {
                    hint.alreadyAuthorized -> "已授权"
                    hint.detectedOnDevice -> "已检测到目录"
                    else -> "常见路径"
                }
                Column(Modifier.fillMaxWidth().testTag("source_hint_${hint.preset.id}"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${hint.preset.appName} · $badge", style = MaterialTheme.typography.bodyMedium)
                    Text(hint.preset.relativePath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(hint.preset.supportSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!hint.alreadyAuthorized) {
                        TextButton(
                            { importFolder(presetInitialUri(hint.preset)) },
                            Modifier.testTag("authorize_source_${hint.preset.id}"),
                            enabled = !scanning,
                        ) { Text("去授权") }
                    }
                }
            }
        }
    }

    removing?.let { folder ->
        MusicSheet(
            canDismiss = { true },
            onDismissRequest = { removing = null },
            title = { Text("移除音乐文件夹？") },
            text = { Text("将移除此目录的授权、歌曲映射及其歌单条目，并从当前队列移除。原文件不会删除。", Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                val complete = LocalMusicSheetComplete.current
                TextButton({ library.removeFolder(folder) { removed(folder) }; complete { removing = null } }, Modifier.testTag("confirm_remove_folder")) { Text("移除") }
            },
            dismissButton = {
                val complete = LocalMusicSheetComplete.current
                TextButton({ complete { removing = null } }, Modifier.testTag("cancel_remove_folder")) { Text("取消") }
            },
        )
    }
}
