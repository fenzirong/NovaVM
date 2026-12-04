package com.novavm.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novavm.app.data.DownloadStatus
import com.novavm.app.data.ImportedRom
import com.novavm.app.data.RomCatalogItem
import com.novavm.app.data.RomDownloadState
import com.novavm.app.data.RomDownloader
import com.novavm.app.data.VmArchitecture
import com.novavm.app.engine.DiskImageInfo
import com.novavm.app.engine.RuntimeCatalog
import com.novavm.app.engine.RuntimePackageItem
import com.novavm.app.engine.RuntimeSetupManager
import com.novavm.app.engine.RuntimeStatus
import com.novavm.app.engine.VmTelemetryMonitor
import com.novavm.app.ui.NovaUiState
import com.novavm.app.ui.NovaVmViewModel
import com.novavm.app.ui.components.NovaTag
import com.novavm.app.ui.components.SectionTitle
import com.novavm.app.ui.components.formatBytes
import com.novavm.app.ui.theme.NovaPalette

/** 分类筛选芯片的固定顺序（第一项表示「不限」）。 */
private val CATEGORY_FILTERS = listOf("全部", "安卓", "轻量 Linux", "开发与安全")

/** 架构筛选芯片（第一项表示「不限」）。 */
private val ARCHITECTURE_FILTERS = listOf("全部架构", "ARM64", "x86_64")

@Composable
fun RomManagerScreen(
    state: NovaUiState,
    vm: NovaVmViewModel
) {
    var pendingArch by remember { mutableStateOf<VmArchitecture?>(null) }
    var showArchDialog by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ImportedRom?>(null) }
    // 「导入 QEMU 二进制」先选目标文件名，再拉起 SAF；两个状态必须分开保存，
    // 否则 Activity 重建后文件名会跟着 URI 一起丢失。
    var pendingBinaryName by remember { mutableStateOf<String?>(null) }
    var showBinaryDialog by remember { mutableStateOf(false) }

    // 镜像市场筛选状态：搜索词 + 分类 + 架构。
    var searchQuery by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf(CATEGORY_FILTERS.first()) }
    var archFilter by remember { mutableStateOf(ARCHITECTURE_FILTERS.first()) }
    var showTermuxGuide by remember { mutableStateOf(false) }

    val runtimeStatus by vm.runtimeStatus.collectAsState()
    val downloads by vm.romDownloads.collectAsState()
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) { vm.refreshRuntimeStatus() }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        // `pendingArch` lives in composition state, so it is dropped when the
        // activity is recreated while the SAF picker is on screen. Falling back
        // to ARM64 keeps the chosen file from being silently ignored.
        val arch = pendingArch ?: VmArchitecture.ARM64
        pendingArch = null
        if (uri != null) vm.importRom(uri, arch)
    }

    val runtimeZipPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importRuntimeZip(uri)
    }

    val runtimeBinaryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = pendingBinaryName
        pendingBinaryName = null
        if (uri != null && target != null) vm.importQemuBinary(uri, target)
    }

    val visibleCatalog = filterCatalog(state.romCatalog, searchQuery, categoryFilter, archFilter)
    val runtimeInstalled = downloads.values.count { it.status == DownloadStatus.COMPLETED }
    val anyRuntimeDownloading = downloads.values.any { it.status == DownloadStatus.DOWNLOADING }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(NovaPalette.Background),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "镜像库",
                    color = NovaPalette.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "// .qcow2 / .img / .iso 本地镜像 · QEMU 运行时 · 开源镜像市场",
                    color = NovaPalette.TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // ------------------------------------------------ QEMU 运行时与固件
        item {
            SectionTitle(
                title = "QEMU 运行时与固件",
                subtitle = "UEFI 固件与两个 QEMU 组件全部就位后，新建的虚拟机才能真的启动"
            )
        }

        item {
            RuntimeEnvironmentCard(
                status = runtimeStatus,
                downloads = downloads,
                busy = state.loading,
                termuxGuideVisible = showTermuxGuide,
                onToggleTermuxGuide = { showTermuxGuide = !showTermuxGuide },
                onCopyTermuxGuide = {
                    clipboard.setText(AnnotatedString(RuntimeCatalog.termuxInstallGuide))
                },
                onScanLocal = { vm.scanAndImportLocalRuntime() },
                onDownload = { vm.downloadRuntimePackage(it) },
                onCancelDownload = { vm.cancelRomDownload(it.id) },
                onImportZip = {
                    runtimeZipPicker.launch(arrayOf("application/zip", "application/octet-stream"))
                },
                onImportBinary = { showBinaryDialog = true }
            )
        }

        item {
            Button(
                onClick = { showArchDialog = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("导入本地镜像 (SAF)", fontWeight = FontWeight.SemiBold)
            }
        }

        // ------------------------------------------------------ 已导入本地 ROM
        item {
            SectionTitle(
                title = "本地镜像",
                subtitle = "${state.importedRoms.size} 个文件 · 存放于私有沙箱"
            )
        }

        if (state.importedRoms.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text("尚未导入镜像", color = NovaPalette.TextPrimary, fontSize = 14.sp)
                        Text(
                            "支持 Android-x86、AOSP GSI 与 Linux 云镜像；也可以创建空磁盘虚拟机，" +
                                "或直接从下方镜像市场下载。下载完成后可一键建机。",
                            color = NovaPalette.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        } else {
            items(state.importedRoms, key = { it.id }) { rom ->
                RomRow(
                    rom = rom,
                    probe = state.probeOf(rom.id),
                    onCreateVm = { vm.createVmFromRom(rom) },
                    onDelete = { deleteTarget = rom }
                )
            }
        }

        // ---------------------------------------------------- 开源镜像市场
        item {
            SectionTitle(
                title = "开源镜像市场",
                subtitle = "${state.romCatalog.size} 款直链镜像 · 官方发布渠道 · 支持断点续传"
            )
        }

        item {
            CatalogFilterBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                category = categoryFilter,
                onCategoryChange = { categoryFilter = it },
                architecture = archFilter,
                onArchitectureChange = { archFilter = it }
            )
        }

        item {
            Text(
                text = "共 ${visibleCatalog.size} 款镜像 · 已下载运行时 $runtimeInstalled 个" +
                    if (anyRuntimeDownloading) " · 运行时下载进行中" else "",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        if (visibleCatalog.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text("没有匹配的镜像", color = NovaPalette.TextPrimary, fontSize = 14.sp)
                        Text(
                            "试试清空搜索词，或把分类 / 架构筛选切回「全部」。",
                            color = NovaPalette.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        } else {
            items(visibleCatalog, key = { it.id }) { item ->
                CatalogCard(
                    item = item,
                    download = downloads[item.id],
                    onStartDownload = { vm.startRomDownload(item) },
                    onCancelDownload = { vm.cancelRomDownload(item.id) }
                )
            }
        }
    }

    if (showArchDialog) {
        AlertDialog(
            onDismissRequest = { showArchDialog = false },
            title = { Text("选择镜像架构") },
            text = { Text("请选择与镜像匹配的客户机架构，创建虚拟机时将按此架构生成 QEMU 参数。") },
            confirmButton = {
                TextButton(onClick = {
                    showArchDialog = false
                    pendingArch = VmArchitecture.ARM64
                    picker.launch(arrayOf("*/*"))
                }) { Text("ARM64", color = NovaPalette.Cyan) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showArchDialog = false
                    pendingArch = VmArchitecture.X86_64
                    picker.launch(arrayOf("*/*"))
                }) { Text("X86_64", color = NovaPalette.Violet) }
            },
            containerColor = NovaPalette.SurfaceElevated
        )
    }

    if (showBinaryDialog) {
        AlertDialog(
            onDismissRequest = { showBinaryDialog = false },
            title = { Text("选择要导入的运行时文件") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "QEMU 程序必须是有效的 ELF 可执行文件；导入后写入 runtime/bin，" +
                            "并自动补齐可执行权限。",
                        color = NovaPalette.TextMuted,
                        fontSize = 11.sp
                    )
                    RuntimeSetupManager.ALLOWED_NAMES.sorted().forEach { name ->
                        TextButton(onClick = {
                            showBinaryDialog = false
                            pendingBinaryName = name
                            runtimeBinaryPicker.launch(arrayOf("*/*"))
                        }) {
                            Text(
                                text = name,
                                color = if (name in RuntimeSetupManager.EXECUTABLE_NAMES) {
                                    NovaPalette.Cyan
                                } else {
                                    NovaPalette.Violet
                                },
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBinaryDialog = false }) { Text("取消") }
            },
            containerColor = NovaPalette.SurfaceElevated
        )
    }

    deleteTarget?.let { rom ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除镜像 ${rom.displayName}？") },
            text = { Text("将从私有镜像目录中删除该文件，已引用它的虚拟机需要重新选择镜像。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteRom(rom.id)
                    deleteTarget = null
                }) { Text("删除", color = NovaPalette.Coral) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            },
            containerColor = NovaPalette.SurfaceElevated
        )
    }
}

// ------------------------------------------------------------ 运行时环境卡片

@Composable
private fun RuntimeEnvironmentCard(
    status: RuntimeStatus,
    downloads: Map<String, RomDownloadState>,
    busy: Boolean,
    termuxGuideVisible: Boolean,
    onToggleTermuxGuide: () -> Unit,
    onCopyTermuxGuide: () -> Unit,
    onScanLocal: () -> Unit,
    onDownload: (RuntimePackageItem) -> Unit,
    onCancelDownload: (RuntimePackageItem) -> Unit,
    onImportZip: () -> Unit,
    onImportBinary: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = null,
                    tint = NovaPalette.Cyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "QEMU 运行时环境",
                    color = NovaPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                NovaTag(
                    text = if (status.isReady) "已就绪" else "待配置",
                    color = if (status.isReady) NovaPalette.Emerald else NovaPalette.Amber
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RuntimePill("qemu-system-aarch64", status.qemuAarch64Path)
                RuntimePill("qemu-system-x86_64", status.qemuX86_64Path)
                RuntimePill("qemu-img", status.qemuImgPath)
                RuntimePill("UEFI 固件", status.uefiArm64Path)
            }

            Text(
                text = "运行时总占用 ${VmTelemetryMonitor.formatBytes(status.totalRuntimeBytes)} · " +
                    "存放于私有目录 runtime/bin 与 runtime/firmware",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )

            // ------------------------------------------------ 在线下载列表
            Text(
                text = "在线下载运行时 / UEFI 固件",
                color = NovaPalette.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 2.dp)
            )
            Text(
                text = "直连官方发布源，下载完成后自动安装并补齐可执行权限。",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )

            RuntimeCatalog.items.forEach { item ->
                RuntimePackageRow(
                    item = item,
                    download = downloads[item.id],
                    onDownload = { onDownload(item) },
                    onCancel = { onCancelDownload(item) }
                )
            }

            // ------------------------------------------------ 扫描 / Termux 指引
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onScanLocal,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = null,
                        tint = NovaPalette.Emerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (busy) "扫描中…" else "自动扫描本机 QEMU",
                        color = NovaPalette.Emerald,
                        fontSize = 11.sp
                    )
                }
                OutlinedButton(
                    onClick = onToggleTermuxGuide,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.Terminal,
                        contentDescription = null,
                        tint = NovaPalette.Violet,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (termuxGuideVisible) "收起 Termux 指引" else "Termux 获取命令",
                        color = NovaPalette.Violet,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (termuxGuideVisible) {
                            Icons.Default.KeyboardArrowUp
                        } else {
                            Icons.Default.KeyboardArrowDown
                        },
                        contentDescription = null,
                        tint = NovaPalette.Violet,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (termuxGuideVisible) {
                TermuxGuideCard(onCopy = onCopyTermuxGuide)
            }

            Button(
                onClick = onImportZip,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("导入运行时包 (.zip)", fontSize = 12.sp)
            }

            OutlinedButton(
                onClick = onImportBinary,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    Icons.Default.Upload,
                    contentDescription = null,
                    tint = NovaPalette.Violet,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("导入 QEMU 二进制", color = NovaPalette.Violet, fontSize = 12.sp)
            }

            Text(
                text = "提示：把 qemu-system-aarch64 / qemu-system-x86_64 / qemu-img 与 " +
                    "${RuntimeSetupManager.UEFI_AARCH64} 放进 zip 的任意子目录即可，其余内容会被忽略。",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
        }
    }
}

/** 运行时目录里的一条可下载项：说明 + 进度条 + 下载 / 取消。 */
@Composable
private fun RuntimePackageRow(
    item: RuntimePackageItem,
    download: RomDownloadState?,
    onDownload: () -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(NovaPalette.SurfaceMuted.copy(alpha = 0.35f))
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.name,
                color = NovaPalette.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            NovaTag(item.approxSizeLabel, NovaPalette.TextMuted)
        }
        Text(
            text = "${RuntimeCatalog.kindLabel(item.kind)} · ${item.version}",
            color = NovaPalette.TextMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(top = 3.dp)
        )
        Text(
            text = item.description,
            color = NovaPalette.TextSecondary,
            fontSize = 11.sp,
            maxLines = 3,
            modifier = Modifier.padding(top = 5.dp)
        )
        DownloadControl(
            download = download,
            startLabel = "下载",
            onStartDownload = onDownload,
            onCancelDownload = onCancel,
            browserUrl = item.downloadUrl
        )
    }
}

/** 「Termux 获取命令」可折叠指引，附一键复制按钮。 */
@Composable
private fun TermuxGuideCard(onCopy: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(NovaPalette.SurfaceElevated)
            .border(1.dp, NovaPalette.Violet.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Termux 获取 QEMU 二进制",
                color = NovaPalette.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onCopy) {
                Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = null,
                    tint = NovaPalette.Violet,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text("复制", color = NovaPalette.Violet, fontSize = 11.sp)
            }
        }
        Text(
            text = RuntimeCatalog.termuxInstallGuide,
            color = NovaPalette.TextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = "复制后粘到 Termux 执行，回到本页点「自动扫描本机 QEMU」即可完成导入。",
            color = NovaPalette.TextMuted,
            fontSize = 9.sp,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun RuntimePill(name: String, path: String?) {
    val ready = !path.isNullOrBlank()
    val accent = if (ready) NovaPalette.Emerald else NovaPalette.TextMuted
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(NovaPalette.SurfaceMuted.copy(alpha = 0.45f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp)
    ) {
        Text(
            text = name,
            color = if (ready) NovaPalette.Cyan else NovaPalette.TextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
        Text(
            text = if (ready) "已就绪" else "未导入",
            color = accent,
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

// ------------------------------------------------------------------- 本地镜像

@Composable
private fun RomRow(
    rom: ImportedRom,
    probe: DiskImageInfo?,
    onCreateVm: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(NovaPalette.CyanSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderZip,
                        contentDescription = null,
                        tint = NovaPalette.Cyan,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = rom.displayName,
                        color = NovaPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Text(
                        text = rom.fileName,
                        color = NovaPalette.TextMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NovaTag(
                            text = (probe?.format ?: rom.format).uppercase(),
                            color = if (probe?.isQcow2 == true) NovaPalette.Cyan else NovaPalette.TextSecondary
                        )
                        NovaTag(rom.architecture.name, NovaPalette.Violet)
                        Text(
                            text = formatBytes(
                                if ((probe?.actualSizeBytes ?: 0L) > 0) {
                                    probe!!.actualSizeBytes
                                } else {
                                    rom.sizeBytes
                                }
                            ),
                            color = NovaPalette.TextMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (probe != null && probe.isQcow2) {
                        Text(
                            text = "qcow2 v${probe.version} · 虚拟容量 ${formatBytes(probe.virtualSizeBytes)}",
                            color = NovaPalette.TextMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "删除镜像",
                        tint = NovaPalette.Coral,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            OutlinedButton(
                onClick = onCreateVm,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = NovaPalette.Emerald,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("一键建机", color = NovaPalette.Emerald, fontSize = 12.sp)
            }
        }
    }
}

// ----------------------------------------------------------------- 市场筛选栏

@Composable
private fun CatalogFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    category: String,
    onCategoryChange: (String) -> Unit,
    architecture: String,
    onArchitectureChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            label = { Text("搜索镜像名称 / 描述 / 标签", fontSize = 11.sp) },
            leadingIcon = {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = NovaPalette.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CATEGORY_FILTERS.forEach { option ->
                NovaChip(
                    label = option,
                    selected = option == category,
                    accent = NovaPalette.Cyan,
                    onClick = { onCategoryChange(option) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ARCHITECTURE_FILTERS.forEach { option ->
                NovaChip(
                    label = option,
                    selected = option == architecture,
                    accent = NovaPalette.Violet,
                    onClick = { onArchitectureChange(option) }
                )
            }
        }
    }
}

/** 通用筛选芯片：自定义外观，与 Nova 配色保持一致。 */
@Composable
private fun NovaChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    val color = if (selected) accent else NovaPalette.TextSecondary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) {
                    accent.copy(alpha = 0.18f)
                } else {
                    NovaPalette.SurfaceMuted.copy(alpha = 0.5f)
                }
            )
            .border(1.dp, color.copy(alpha = if (selected) 0.6f else 0.25f), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

// ------------------------------------------------------------------- 目录卡片

@Composable
private fun CatalogCard(
    item: RomCatalogItem,
    download: RomDownloadState?,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = null,
                    tint = NovaPalette.Cyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = item.name,
                    color = NovaPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                NovaTag(item.architecture.name, NovaPalette.Violet)
            }

            Text(
                text = "${item.version} · ${item.category}",
                color = NovaPalette.TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 4.dp)
            )

            if (item.tags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item.tags.forEach { tag -> NovaTag(tag, tagAccent(tag)) }
                }
            }

            Text(
                text = item.description,
                color = NovaPalette.TextSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp)
            )

            Text(
                text = "文件：${item.fileName.ifBlank { "（由链接推断）" }} · 约 ${item.approxSizeMb} MB",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 6.dp)
            )

            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NovaTag(item.license, NovaPalette.TextMuted)
                if (item.requiresKvm) {
                    NovaTag("需 KVM", NovaPalette.Amber)
                }
                if (item.mirrorUrl.isNotBlank()) {
                    NovaTag("含备用镜像", NovaPalette.Emerald)
                }
                if (item.extraMirrors.isNotEmpty()) {
                    NovaTag("${item.extraMirrors.size} 条备用直链", NovaPalette.Emerald)
                }
            }

            DownloadControl(
                download = download,
                startLabel = "下载",
                onStartDownload = onStartDownload,
                onCancelDownload = onCancelDownload,
                browserUrl = item.downloadUrl
            )
        }
    }
}

/**
 * 「下载」/「取消」/「重试」按钮 + 实时进度条 + 速度与已下载 / 总字节。
 *
 * [browserUrl] 非空时，每一行按钮右侧都会多一个紧凑的「浏览器」入口：把直链交给
 * 系统浏览器，绕开「App 内网络被墙 / 镜像对 UA 回 403」这类 App 内无解的情况。
 */
@Composable
private fun DownloadControl(
    download: RomDownloadState?,
    startLabel: String,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    browserUrl: String? = null
) {
    val status = download?.status
    val totalLabel = if (download != null && download.totalBytes > 0L) {
        RomDownloader.formatBytes(download.totalBytes)
    } else {
        "未知"
    }
    val browser = browserUrl?.trim().orEmpty()

    Column(
        modifier = Modifier.padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        when {
            download == null || status == DownloadStatus.IDLE -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DownloadButton(
                        label = startLabel,
                        onClick = onStartDownload,
                        modifier = Modifier.weight(1f)
                    )
                    if (browser.isNotEmpty()) BrowserButton(url = browser)
                }
            }

            status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PAUSED -> {
                Text(
                    text = "${download.percentLabel} · ${download.speedLabel} · " +
                        "${RomDownloader.formatBytes(download.downloadedBytes)} / $totalLabel",
                    color = NovaPalette.Cyan,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                LinearProgressIndicator(
                    progress = { download.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = NovaPalette.Cyan,
                    trackColor = NovaPalette.SurfaceMuted
                )
                Text(
                    text = "保存为 ${download.fileName} · 当前速度 " +
                        RomDownloader.formatSpeed(download.speedBytesPerSec),
                    color = NovaPalette.TextMuted,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("取消", color = NovaPalette.Coral, fontSize = 12.sp)
                    }
                    if (browser.isNotEmpty()) BrowserButton(url = browser)
                }
            }

            status == DownloadStatus.COMPLETED -> {
                Text(
                    text = "已完成：${download.fileName} · " +
                        RomDownloader.formatBytes(download.downloadedBytes),
                    color = NovaPalette.Emerald,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = download.errorMessage
                        ?: download.savedPath
                        ?: "已自动登记到本地镜像库",
                    color = NovaPalette.TextMuted,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2
                )
            }

            // 失败必须把 errorMessage 原样摊开：这是用户唯一能判断「是域名不通、
            // 镜像 403、返回 HTML 还是装不上」的信息，藏在日志里等于没有。
            status == DownloadStatus.FAILED -> {
                Text(
                    text = "下载失败",
                    color = NovaPalette.Coral,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = download.errorMessage
                        ?: "未知原因；可点「重试」，或点右侧「浏览器」直接打开直链。",
                    color = NovaPalette.Coral,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 5
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DownloadButton(
                        label = "重试",
                        onClick = onStartDownload,
                        modifier = Modifier.weight(1f)
                    )
                    if (browser.isNotEmpty()) BrowserButton(url = browser)
                }
            }

            else -> {
                Text(
                    text = download.errorMessage ?: "已取消下载",
                    color = NovaPalette.TextMuted,
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DownloadButton(
                        label = "重试",
                        onClick = onStartDownload,
                        modifier = Modifier.weight(1f)
                    )
                    if (browser.isNotEmpty()) BrowserButton(url = browser)
                }
            }
        }
    }
}

@Composable
private fun DownloadButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = NovaPalette.Cyan,
            contentColor = Color(0xFF04121C)
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    ) {
        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * 紧凑的「浏览器」按钮：一键把直链丢给系统浏览器。
 *
 * 存在的意义是兜底——镜像站按 UA / 地域 / 运营商挑请求时，App 内的
 * `HttpURLConnection` 可能永远 403 或被劫持，而用户手机上的浏览器能下得动。
 * 拉起失败（极简 ROM 里没有浏览器）就静默忽略，不打断下载流程。
 */
@Composable
private fun BrowserButton(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    OutlinedButton(
        onClick = {
            val target = url.trim()
            if (target.isNotEmpty()) {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(target))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        },
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        modifier = modifier
    ) {
        Icon(
            imageVector = Icons.Default.Public,
            contentDescription = null,
            tint = NovaPalette.Cyan,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "浏览器",
            color = NovaPalette.Cyan,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

// ------------------------------------------------------------------- helpers

/** 标签配色：推荐、镜像源、体积、GMS 各有固定色，方便一眼扫读。 */
private fun tagAccent(tag: String): Color = when {
    tag.contains("推荐") -> NovaPalette.Emerald
    tag.contains("清华") || tag.contains("镜像") -> NovaPalette.Cyan
    tag.contains("MB") -> NovaPalette.Amber
    tag.contains("GMS") -> NovaPalette.Violet
    tag.contains("ARM64") || tag.contains("Android") -> NovaPalette.Cyan
    else -> NovaPalette.TextSecondary
}

/** 搜索词命中名称 / 描述 / 标签（大小写不敏感）。 */
private fun matchesQuery(item: RomCatalogItem, query: String): Boolean {
    val keyword = query.trim()
    if (keyword.isEmpty()) return true
    val haystack = buildString {
        append(item.name)
        append(' ')
        append(item.version)
        append(' ')
        append(item.description)
        append(' ')
        append(item.tags.joinToString(" "))
    }
    return haystack.contains(keyword, ignoreCase = true)
}

/** 分类 + 架构 + 搜索词三重过滤。 */
private fun filterCatalog(
    catalog: List<RomCatalogItem>,
    query: String,
    category: String,
    architecture: String
): List<RomCatalogItem> {
    val allCategories = CATEGORY_FILTERS.first()
    val allArchitectures = ARCHITECTURE_FILTERS.first()
    return catalog.filter { item ->
        val categoryOk = category == allCategories || item.category == category
        val archOk = when {
            architecture == allArchitectures -> true
            architecture == "ARM64" -> item.architecture == VmArchitecture.ARM64
            else -> item.architecture == VmArchitecture.X86_64
        }
        categoryOk && archOk && matchesQuery(item, query)
    }
}
