package app.lusound.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.lusound.core.model.InstalledPluginRecord
import app.lusound.core.model.PluginDiagnosticLog
import app.lusound.core.model.PluginKind
import app.lusound.core.model.PluginUpdateAlert
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarScrollConnection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Liquid Glass Plugin Center for LX Custom Sources and Sonora JS Catalog plugins.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PluginCenterScreen(
    navScroll: FloatingTabBarScrollConnection,
    plugins: List<InstalledPluginRecord>,
    updateAlerts: Map<String, PluginUpdateAlert>,
    busy: Boolean,
    pendingWebUpdateUrl: String?,
    onBack: () -> Unit,
    onPickLocalScript: () -> Unit,
    onImportUrl: (String) -> Unit,
    onImportSamples: () -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onSetPrimary: (String) -> Unit,
    onRemove: (String) -> Unit,
    onUpdatePluginInPlace: (String, String) -> Unit,
    onDismissUpdateAlert: (String) -> Unit,
    onDismissPendingWebUpdate: () -> Unit,
    onLoadLogs: suspend (String) -> List<PluginDiagnosticLog>,
) {
    val context = LocalContext.current
    var showUrlDialog by remember { mutableStateOf(false) }
    var targetUpdatePluginId by remember { mutableStateOf<String?>(null) }
    var urlInput by rememberSaveable { mutableStateOf("") }
    var expandedLogsPluginId by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(navScroll)
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
            .testTag("plugin_center_screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("plugin_center_back"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回设置")
                }
                Column(Modifier.weight(1f)) {
                    Text("插件中心", style = MaterialTheme.typography.headlineLarge)
                    Text(
                        "支持 LX 自定义音源与 Sonora 目录扩展（QuickJS 沙盒）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (busy) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }

        if (pendingWebUpdateUrl != null) {
            item {
                SettingsGroup {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "需要通过网页完成插件下载或更新",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            pendingWebUpdateUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TextButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, pendingWebUpdateUrl.toUri()),
                                        )
                                    }
                                    onDismissPendingWebUpdate()
                                },
                            ) { Text("在浏览器打开") }
                            TextButton(onClick = onDismissPendingWebUpdate) { Text("关闭") }
                        }
                    }
                }
            }
        }

        item {
            ConvxSettingsHeader("导入插件")
            SettingsGroup {
                ConvxSettingsAction(
                    icon = Icons.Rounded.Add,
                    title = "从本地选择 .js 脚本",
                    tag = "plugin_import_local",
                    enabled = !busy,
                    action = onPickLocalScript,
                )
                ConvxSettingsDivider()
                ConvxSettingsAction(
                    icon = Icons.Rounded.Link,
                    title = "从 URL 导入脚本",
                    tag = "plugin_import_url",
                    enabled = !busy,
                    action = {
                        targetUpdatePluginId = null
                        urlInput = ""
                        showUrlDialog = true
                    },
                )
                ConvxSettingsDivider()
                ConvxSettingsAction(
                    icon = Icons.Rounded.Extension,
                    title = "导入示例插件（示范音源 + 目录搜索）",
                    tag = "plugin_import_samples",
                    enabled = !busy,
                    action = onImportSamples,
                )
            }
        }

        item {
            ConvxSettingsHeader("已安装插件（${plugins.size}）")
        }

        if (plugins.isEmpty()) {
            item {
                SettingsGroup {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("尚未安装任何插件", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "可通过上方本地 .js 文件、URL 链接或示例插件导入，在独立 QuickJS 沙盒中运行。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(plugins, key = { it.id }) { plugin ->
                PluginRecordCard(
                    record = plugin,
                    alert = updateAlerts[plugin.id],
                    busy = busy,
                    logsExpanded = expandedLogsPluginId == plugin.id,
                    onToggleLogs = {
                        expandedLogsPluginId = if (expandedLogsPluginId == plugin.id) null else plugin.id
                    },
                    onSetEnabled = { enabled -> onSetEnabled(plugin.id, enabled) },
                    onSetPrimary = { onSetPrimary(plugin.id) },
                    onRemove = { onRemove(plugin.id) },
                    onOpenUpdateDialog = { prefill ->
                        targetUpdatePluginId = plugin.id
                        urlInput = prefill.orEmpty()
                        showUrlDialog = true
                    },
                    onTriggerDirectUpdate = { url -> onUpdatePluginInPlace(plugin.id, url) },
                    onDismissAlert = { onDismissUpdateAlert(plugin.id) },
                    onLoadLogs = { onLoadLogs(plugin.id) },
                )
            }
        }

        item { Spacer(Modifier.height(120.dp)) }
    }

    if (showUrlDialog) {
        MusicSheet(
            canDismiss = { true },
            onDismissRequest = { showUrlDialog = false },
            title = {
                Text(if (targetUpdatePluginId == null) "从 URL 导入插件" else "通过 URL 原地更新插件")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("https://.../*.js") },
                        colors = musicFieldColors(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("plugin_url_input"),
                    )
                    Text(
                        "仅允许 http/https 链接；若目标返回网页而非脚本文本，将提示在浏览器打开。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                val complete = LocalMusicSheetComplete.current
                TextButton(
                    onClick = {
                        val trimmed = urlInput.trim()
                        if (trimmed.isNotEmpty()) {
                            val updatingId = targetUpdatePluginId
                            if (updatingId == null) {
                                onImportUrl(trimmed)
                            } else {
                                onUpdatePluginInPlace(updatingId, trimmed)
                            }
                            complete { showUrlDialog = false }
                        }
                    },
                ) { Text(if (targetUpdatePluginId == null) "导入" else "更新") }
            },
            dismissButton = {
                val complete = LocalMusicSheetComplete.current
                TextButton(onClick = { complete { showUrlDialog = false } }) { Text("取消") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginRecordCard(
    record: InstalledPluginRecord,
    alert: PluginUpdateAlert?,
    busy: Boolean,
    logsExpanded: Boolean,
    onToggleLogs: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onSetPrimary: () -> Unit,
    onRemove: () -> Unit,
    onOpenUpdateDialog: (String?) -> Unit,
    onTriggerDirectUpdate: (String) -> Unit,
    onDismissAlert: () -> Unit,
    onLoadLogs: suspend () -> List<PluginDiagnosticLog>,
) {
    val colors = MaterialTheme.colorScheme
    var logs by remember(record.id) { mutableStateOf<List<PluginDiagnosticLog>>(emptyList()) }
    LaunchedEffect(logsExpanded, record.id, record.isEnabled, record.lastError) {
        if (logsExpanded) {
            logs = onLoadLogs()
        }
    }

    SettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .testTag("plugin_card_${record.id}"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            record.metadata.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        PluginBadge(
                            text = if (record.kind == PluginKind.LX_CUSTOM_SOURCE) "LX 音源" else "目录扩展",
                            highlighted = false,
                        )
                        if (record.isPrimaryStreamSource) {
                            PluginBadge(text = "主音源", highlighted = true)
                        }
                    }
                    val authorPart = record.metadata.author.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                    Text(
                        "v${record.metadata.version}$authorPart",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                ConvxSettingsSwitch(
                    checked = record.isEnabled,
                    onCheckedChange = onSetEnabled,
                    modifier = Modifier.testTag("plugin_switch_${record.id}"),
                )
            }

            if (record.metadata.description.isNotBlank()) {
                Text(
                    record.metadata.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            if (record.capabilities.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    record.capabilities.forEach { cap ->
                        val qualities = cap.qualities.joinToString("/") { it.rawValue }
                        val label = if (qualities.isNotEmpty()) "${cap.displayName} ($qualities)" else cap.displayName
                        PluginBadge(text = label, highlighted = false)
                    }
                }
            }

            if (!record.lastError.isNullOrBlank()) {
                Text(
                    "运行异常：${record.lastError}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.error.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }

            if (alert != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.primary.copy(alpha = 0.12f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "插件更新提醒",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
                    )
                    if (alert.log.isNotBlank()) {
                        Text(alert.log, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val updateUrl = alert.updateUrl
                        if (!updateUrl.isNullOrBlank()) {
                            TextButton(
                                enabled = !busy,
                                onClick = { onTriggerDirectUpdate(updateUrl) },
                            ) { Text("检查并更新") }
                        }
                        TextButton(onClick = onDismissAlert) { Text("忽略") }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (record.kind == PluginKind.LX_CUSTOM_SOURCE && record.isEnabled && !record.isPrimaryStreamSource) {
                    TextButton(enabled = !busy, onClick = onSetPrimary) {
                        Icon(Icons.Rounded.StarOutline, contentDescription = null)
                        Spacer(Modifier.padding(start = 4.dp))
                        Text("设为主音源")
                    }
                }
                TextButton(enabled = !busy, onClick = { onOpenUpdateDialog(alert?.updateUrl) }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Spacer(Modifier.padding(start = 4.dp))
                    Text("URL 更新")
                }
                TextButton(onClick = onToggleLogs) {
                    Icon(Icons.Rounded.Code, contentDescription = null)
                    Spacer(Modifier.padding(start = 4.dp))
                    Text(if (logsExpanded) "收起日志" else "诊断日志")
                }
                TextButton(enabled = !busy, onClick = onRemove) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = colors.error)
                    Spacer(Modifier.padding(start = 4.dp))
                    Text("卸载", color = colors.error)
                }
            }

            if (logsExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surfaceVariant.copy(alpha = 0.45f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (logs.isEmpty()) {
                        Text(
                            if (record.isEnabled) "暂无沙盒日志" else "插件未启用，无活动运行日志",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        val formatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                        logs.takeLast(30).forEach { entry ->
                            val time = formatter.format(Date(entry.timestampMs))
                            val textColor = when (entry.level) {
                                PluginDiagnosticLog.Level.ERROR -> colors.error
                                PluginDiagnosticLog.Level.WARNING -> colors.tertiary
                                PluginDiagnosticLog.Level.INFO -> colors.onSurfaceVariant
                            }
                            Text(
                                "[$time ${entry.level.rawValue}] ${entry.message}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = textColor,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginBadge(text: String, highlighted: Boolean) {
    val colors = MaterialTheme.colorScheme
    val container = if (highlighted) colors.primary.copy(alpha = 0.16f) else colors.surfaceVariant.copy(alpha = 0.7f)
    val content = if (highlighted) colors.primary else colors.onSurfaceVariant
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = content,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(container)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}
