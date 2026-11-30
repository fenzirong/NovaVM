package com.novavm.app.overlay

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novavm.app.data.VirtualLocationMode
import com.novavm.app.data.VmArchitecture
import com.novavm.app.data.VmProfile
import com.novavm.app.ui.theme.NovaPalette
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * 虚拟 Android 桌面里可以打开的应用。
 *
 * 这些「应用」都是 NovA VM 自己绘制的 Compose 界面，不依赖客户机镜像；
 * 因此无需等待 ROM 启动即可演示完整交互（沙盒桌面模式）。
 */
enum class VirtualAppId {
    SETTINGS,
    FILES,
    TERMINAL,
    GPS,
    APPS,
    RUNTIME_GUIDE
}

private const val SHARE_PATH = "/mnt/novavm_share"

/** 桌面图标 / 标题栏使用的中文名称。 */
private fun appLabel(id: VirtualAppId): String = when (id) {
    VirtualAppId.SETTINGS -> "系统设置"
    VirtualAppId.FILES -> "文件管理"
    VirtualAppId.TERMINAL -> "终端 Shell"
    VirtualAppId.GPS -> "虚拟定位"
    VirtualAppId.APPS -> "已装应用"
    VirtualAppId.RUNTIME_GUIDE -> "运行环境"
}

/** 标题栏副标题，提示该应用的作用。 */
private fun appSubtitle(id: VirtualAppId): String = when (id) {
    VirtualAppId.SETTINGS -> "查看当前虚拟设备的完整参数"
    VirtualAppId.FILES -> "$SHARE_PATH · 宿主共享文件"
    VirtualAppId.TERMINAL -> "Android 14 · toybox sh"
    VirtualAppId.GPS -> "NMEA 注入 · 虚拟位置"
    VirtualAppId.APPS -> "从宿主导入的 APK 暂存区"
    VirtualAppId.RUNTIME_GUIDE -> "免镜像交互式桌面说明"
}

private fun appIcon(id: VirtualAppId): ImageVector = when (id) {
    VirtualAppId.SETTINGS -> Icons.Filled.Settings
    VirtualAppId.FILES -> Icons.Filled.Folder
    VirtualAppId.TERMINAL -> Icons.Filled.Terminal
    VirtualAppId.GPS -> Icons.Filled.Place
    VirtualAppId.APPS -> Icons.Filled.Apps
    VirtualAppId.RUNTIME_GUIDE -> Icons.Filled.Memory
}

private fun appGradient(id: VirtualAppId): List<Color> = when (id) {
    VirtualAppId.SETTINGS -> listOf(Color(0xFF3B82F6), Color(0xFF6366F1))
    VirtualAppId.FILES -> listOf(Color(0xFFF59E0B), Color(0xFFF97316))
    VirtualAppId.TERMINAL -> listOf(Color(0xFF22C55E), Color(0xFF0E9F6E))
    VirtualAppId.GPS -> listOf(Color(0xFF38BDF8), Color(0xFF0284C7))
    VirtualAppId.APPS -> listOf(Color(0xFFA78BFA), Color(0xFF7C3AED))
    VirtualAppId.RUNTIME_GUIDE -> listOf(Color(0xFFF472B6), Color(0xFFDB2777))
}

/**
 * VMOS Pro 风格的虚拟 Android OS 桌面。
 *
 * 层次结构：动态渐变壁纸 → 虚拟状态栏 → 桌面（时间卡片 / 应用图标网格 / 快捷入口）
 * → 内嵌虚拟应用窗口 → 多任务最近应用视图。
 *
 * 所有文案均为简体中文；所有数据都来自 [profile]，因此同一份 Compose 可以
 * 直接复用在不同的虚拟机之间。
 */
@Composable
fun VirtualAndroidDesktop(
    profile: VmProfile,
    sharedFiles: List<File>,
    stagedApks: List<String>,
    activeApp: VirtualAppId?,
    recentApps: List<VirtualAppId>,
    showRecents: Boolean,
    onOpenApp: (VirtualAppId) -> Unit,
    onCloseApp: () -> Unit,
    onCloseRecents: () -> Unit,
    onOpenHostSettings: () -> Unit,
    onOpenHostRoms: () -> Unit,
    onOpenHostTransfer: () -> Unit,
    onToggleGpsJoystick: () -> Unit,
    onSwitchToConsole: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wallShift by rememberInfiniteTransition(label = "virtual-wallpaper").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wall-shift"
    )
    val clockText = rememberClockText()
    val sharedDir = remember(sharedFiles) { sharedFiles.firstOrNull()?.parentFile }

    Box(modifier = modifier.fillMaxSize().background(NovaPalette.Background)) {
        VirtualWallpaper(shift = wallShift)
        Column(modifier = Modifier.fillMaxSize()) {
            VirtualStatusBar(profile = profile, timeText = clockText)
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                DesktopHome(
                    profile = profile,
                    timeText = clockText,
                    onOpenApp = onOpenApp,
                    onOpenHostSettings = onOpenHostSettings,
                    onOpenHostRoms = onOpenHostRoms,
                    onOpenHostTransfer = onOpenHostTransfer,
                    onSwitchToConsole = onSwitchToConsole
                )
                if (activeApp != null) {
                    VirtualAppWindow(
                        app = activeApp,
                        profile = profile,
                        sharedFiles = sharedFiles,
                        stagedApks = stagedApks,
                        sharedDir = sharedDir,
                        onClose = onCloseApp,
                        onOpenHostSettings = onOpenHostSettings,
                        onOpenHostRoms = onOpenHostRoms,
                        onOpenHostTransfer = onOpenHostTransfer,
                        onToggleGpsJoystick = onToggleGpsJoystick,
                        onSwitchToConsole = onSwitchToConsole
                    )
                }
            }
        }
        if (showRecents) {
            RecentsOverlay(
                recentApps = recentApps,
                onOpen = onOpenApp,
                onClose = onCloseRecents
            )
        }
    }
}

// region 壁纸与状态栏

@Composable
private fun VirtualWallpaper(shift: Float) {
    val top = lerp(Color(0xFF071420), NovaPalette.CyanSoft, shift)
    val middle = lerp(Color(0xFF0B1A2B), Color(0xFF16233B), shift)
    val bottom = lerp(Color(0xFF0D1117), Color(0xFF060C14), shift)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(top, middle, bottom)))
    ) {
        Box(
            modifier = Modifier
                .size(280.dp)
                .offset(x = (-90).dp, y = (-60).dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            NovaPalette.Cyan.copy(alpha = 0.18f + 0.08f * shift),
                            Color.Transparent
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .size(240.dp)
                .offset(x = 210.dp, y = 120.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            NovaPalette.Violet.copy(alpha = 0.16f + 0.06f * shift),
                            Color.Transparent
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .size(200.dp)
                .offset(x = 40.dp, y = 420.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            NovaPalette.Emerald.copy(alpha = 0.10f + 0.05f * shift),
                            Color.Transparent
                        )
                    )
                )
        )
    }
}

@Composable
private fun VirtualStatusBar(profile: VmProfile, timeText: String) {
    val sensors = profile.sensors
    val batteryLevel =
        if (sensors.batteryOverrideEnabled) sensors.batteryLevel.coerceIn(0, 100) else 100
    val charging = sensors.batteryOverrideEnabled && sensors.batteryCharging
    val carrier = profile.extendedIdentity.carrierName.ifBlank { "NovA VM 虚拟网络" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0x40000000))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = timeText,
            style = MaterialTheme.typography.labelLarge,
            color = NovaPalette.TextPrimary,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = carrier,
            style = MaterialTheme.typography.labelSmall,
            color = NovaPalette.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.weight(1f))
        Icon(
            imageVector = Icons.Filled.Wifi,
            contentDescription = "Wi-Fi 已连接",
            tint = NovaPalette.TextSecondary,
            modifier = Modifier.size(15.dp)
        )
        if (profile.virtualLocation.enabled) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Filled.Place,
                contentDescription = "虚拟定位已开启",
                tint = NovaPalette.Cyan,
                modifier = Modifier.size(15.dp)
            )
        }
        if (profile.rootXposed.rootEnabled) {
            Spacer(modifier = Modifier.width(8.dp))
            StatusBadge(text = "Root", color = NovaPalette.Emerald)
        }
        if (profile.gms.enabled) {
            Spacer(modifier = Modifier.width(6.dp))
            StatusBadge(text = "GMS", color = NovaPalette.Violet)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = "$batteryLevel%",
            style = MaterialTheme.typography.labelSmall,
            color = NovaPalette.TextPrimary
        )
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = if (charging) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryFull,
            contentDescription = if (charging) "正在充电" else "电池",
            tint = if (charging) NovaPalette.Emerald else NovaPalette.TextPrimary,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun StatusBadge(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = color
        )
    }
}

// endregion

// region 桌面

@Composable
private fun DesktopHome(
    profile: VmProfile,
    timeText: String,
    onOpenApp: (VirtualAppId) -> Unit,
    onOpenHostSettings: () -> Unit,
    onOpenHostRoms: () -> Unit,
    onOpenHostTransfer: () -> Unit,
    onSwitchToConsole: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp)
    ) {
        ClockCard(profile = profile, timeText = timeText)
        Spacer(modifier = Modifier.height(18.dp))
        AppGrid(onOpenApp = onOpenApp)
        Spacer(modifier = Modifier.height(16.dp))
        ReadyStrip(onOpenHostRoms = onOpenHostRoms)
        Spacer(modifier = Modifier.height(14.dp))
        HostShortcuts(
            onOpenHostSettings = onOpenHostSettings,
            onOpenHostTransfer = onOpenHostTransfer,
            onSwitchToConsole = onSwitchToConsole,
            onOpenHostRoms = onOpenHostRoms
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(NovaPalette.Border)
            )
        }
    }
}

@Composable
private fun ClockCard(profile: VmProfile, timeText: String) {
    val location = profile.virtualLocation
    val dateText = remember {
        SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date())
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0x331E88E5),
                        Color(0x1F0F172A),
                        Color(0x2A22C55E)
                    )
                )
            )
            .border(1.dp, NovaPalette.Cyan.copy(alpha = 0.28f), RoundedCornerShape(24.dp))
            .padding(20.dp)
    ) {
        Text(
            text = timeText,
            style = MaterialTheme.typography.displaySmall.copy(
                fontSize = 46.sp,
                fontWeight = FontWeight.Light
            ),
            color = NovaPalette.TextPrimary
        )
        Text(
            text = dateText,
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.PhoneAndroid,
                contentDescription = null,
                tint = NovaPalette.Cyan,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "伪装机型 · ${profile.deviceSpoof.model}",
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Place,
                contentDescription = null,
                tint = if (location.enabled) NovaPalette.Cyan else NovaPalette.TextMuted,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (location.enabled) {
                    "当前虚拟位置 · ${location.presetName} " +
                        "${formatCoord(location.latitude)}, ${formatCoord(location.longitude)}"
                } else {
                    "当前虚拟位置 · 未开启（真实 GPS 不会被改写）"
                },
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AppGrid(onOpenApp: (VirtualAppId) -> Unit) {
    val apps = VirtualAppId.entries
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        apps.chunked(3).forEach { rowApps ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowApps.forEach { app ->
                    AppTile(
                        app = app,
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenApp(app) }
                    )
                }
                repeat(3 - rowApps.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AppTile(app: VirtualAppId, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(appGradient(app)))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = appIcon(app),
                contentDescription = appLabel(app),
                tint = Color.White,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = appLabel(app),
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ReadyStrip(onOpenHostRoms: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NovaPalette.Surface.copy(alpha = 0.72f))
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(NovaPalette.Emerald)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "沙盒桌面模式 · 已就绪",
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.weight(1f))
        PillButton(text = "导入 QEMU/ROM", onClick = onOpenHostRoms)
    }
}

@Composable
private fun HostShortcuts(
    onOpenHostSettings: () -> Unit,
    onOpenHostTransfer: () -> Unit,
    onSwitchToConsole: () -> Unit,
    onOpenHostRoms: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ShortcutItem(
            icon = Icons.Filled.Settings,
            label = "高级设置",
            modifier = Modifier.weight(1f),
            onClick = onOpenHostSettings
        )
        ShortcutItem(
            icon = Icons.Filled.Storage,
            label = "文件互传",
            modifier = Modifier.weight(1f),
            onClick = onOpenHostTransfer
        )
        ShortcutItem(
            icon = Icons.Filled.Speed,
            label = "引导控制台",
            modifier = Modifier.weight(1f),
            onClick = onSwitchToConsole
        )
        ShortcutItem(
            icon = Icons.Filled.Refresh,
            label = "镜像库",
            modifier = Modifier.weight(1f),
            onClick = onOpenHostRoms
        )
    }
}

@Composable
private fun ShortcutItem(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(NovaPalette.Surface.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = NovaPalette.TextSecondary,
            modifier = Modifier.size(17.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = NovaPalette.TextMuted,
            maxLines = 1
        )
    }
}

// endregion

// region 内嵌虚拟应用窗口

@Composable
private fun VirtualAppWindow(
    app: VirtualAppId,
    profile: VmProfile,
    sharedFiles: List<File>,
    stagedApks: List<String>,
    sharedDir: File?,
    onClose: () -> Unit,
    onOpenHostSettings: () -> Unit,
    onOpenHostRoms: () -> Unit,
    onOpenHostTransfer: () -> Unit,
    onToggleGpsJoystick: () -> Unit,
    onSwitchToConsole: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NovaPalette.Background.copy(alpha = 0.97f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NovaPalette.Surface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(appGradient(app))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(app),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(17.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = appLabel(app),
                    style = MaterialTheme.typography.titleSmall,
                    color = NovaPalette.TextPrimary
                )
                Text(
                    text = appSubtitle(app),
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回虚拟桌面",
                    tint = NovaPalette.TextSecondary
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (app) {
                VirtualAppId.SETTINGS -> SettingsAppContent(
                    profile = profile,
                    onOpenHostSettings = onOpenHostSettings
                )
                VirtualAppId.FILES -> FilesAppContent(
                    sharedFiles = sharedFiles,
                    onOpenHostTransfer = onOpenHostTransfer
                )
                VirtualAppId.TERMINAL -> TerminalAppContent(
                    profile = profile,
                    sharedDir = sharedDir
                )
                VirtualAppId.GPS -> GpsAppContent(
                    profile = profile,
                    onToggleGpsJoystick = onToggleGpsJoystick,
                    onOpenMapPicker = onOpenHostSettings
                )
                VirtualAppId.APPS -> AppsAppContent(
                    stagedApks = stagedApks,
                    onOpenHostTransfer = onOpenHostTransfer
                )
                VirtualAppId.RUNTIME_GUIDE -> RuntimeGuideContent(
                    onOpenHostRoms = onOpenHostRoms,
                    onSwitchToConsole = onSwitchToConsole
                )
            }
        }
    }
}

@Composable
private fun SettingsAppContent(profile: VmProfile, onOpenHostSettings: () -> Unit) {
    val spoof = profile.deviceSpoof
    val identity = profile.extendedIdentity
    val hardware = profile.hardware
    val archLabel = if (profile.architecture == VmArchitecture.ARM64) "ARM64 (aarch64)" else "x86_64"
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        SectionTitle(text = "虚拟设备参数")
        InfoRow(label = "机型", value = spoof.model)
        InfoRow(label = "预设", value = spoof.presetName)
        InfoRow(label = "品牌 / 厂商", value = "${spoof.brand} / ${spoof.manufacturer}")
        InfoRow(label = "设备代号", value = "${spoof.device} · ${spoof.board}")
        InfoRow(label = "IMEI", value = spoof.imei.ifBlank { "未生成" })
        InfoRow(label = "Android ID", value = spoof.androidId.ifBlank { "未生成" })
        InfoRow(label = "IMSI", value = identity.imsi.ifBlank { "未生成" })
        InfoRow(label = "ICCID", value = identity.iccid.ifBlank { "未生成" })
        InfoRow(
            label = "运营商",
            value = identity.carrierName.ifBlank { "未配置" } +
                if (identity.mccMnc.isBlank()) "" else "（${identity.mccMnc}）"
        )
        InfoRow(label = "Wi-Fi MAC", value = spoof.wifiMac.ifBlank { "未生成" })
        InfoRow(label = "序列号", value = identity.serialNumber.ifBlank { "未生成" })

        Spacer(modifier = Modifier.height(14.dp))
        SectionTitle(text = "虚拟硬件")
        InfoRow(label = "CPU", value = "$archLabel · ${hardware.cpuCores} 核")
        InfoRow(label = "RAM", value = "${hardware.ramMb} MB")
        InfoRow(label = "磁盘", value = "${hardware.diskSizeGb} GB")
        InfoRow(label = "分辨率", value = "${hardware.width} × ${hardware.height}")
        InfoRow(label = "DPI", value = hardware.dpi.toString())
        InfoRow(label = "目标帧率", value = "${hardware.targetFps} FPS")
        InfoRow(label = "GPU 模式", value = hardware.gpuMode.name)

        Spacer(modifier = Modifier.height(14.dp))
        SectionTitle(text = "环境与传感器")
        InfoRow(label = "Root", value = if (profile.rootXposed.rootEnabled) "已开启" else "未开启")
        InfoRow(label = "Xposed", value = if (profile.rootXposed.xposedEnabled) "已开启" else "未开启")
        InfoRow(
            label = "SELinux",
            value = if (profile.rootXposed.selinuxPermissive) "permissive" else "enforcing"
        )
        InfoRow(label = "GMS / MicroG", value = if (profile.gms.enabled) "已启用" else "未启用")
        InfoRow(
            label = "虚拟电池",
            value = if (profile.sensors.batteryOverrideEnabled) {
                "${profile.sensors.batteryLevel}% · " +
                    if (profile.sensors.batteryCharging) "充电中" else "未充电"
            } else {
                "跟随宿主"
            }
        )
        InfoRow(
            label = "相机 / 麦克风",
            value = (if (profile.sensors.virtualCameraEnabled) "虚拟相机" else "禁用相机") + " · " +
                if (profile.sensors.virtualMicEnabled) "虚拟麦克风" else "禁用麦克风"
        )
        InfoRow(
            label = "计步器",
            value = if (profile.sensors.stepCounterEnabled) {
                "${profile.sensors.dailySteps} 步/天"
            } else {
                "未启用"
            }
        )
        InfoRow(label = "指纹", value = spoof.buildFingerprint, monospace = true)

        Spacer(modifier = Modifier.height(18.dp))
        PrimaryButton(
            text = "前往宿主高级设置",
            icon = Icons.Filled.Settings,
            onClick = onOpenHostSettings
        )
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun FilesAppContent(sharedFiles: List<File>, onOpenHostTransfer: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "共享目录 · 共 ${sharedFiles.size} 个文件",
                style = MaterialTheme.typography.labelMedium,
                color = NovaPalette.TextSecondary,
                modifier = Modifier.weight(1f)
            )
            PillButton(text = "前往文件互传", onClick = onOpenHostTransfer)
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (sharedFiles.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.Folder,
                title = "共享目录还是空的",
                description = "可以通过宿主「文件互传」把照片、文档或 APK 推送到 $SHARE_PATH。",
                actionText = "打开文件互传",
                onAction = onOpenHostTransfer
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(sharedFiles) { file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NovaPalette.Surface.copy(alpha = 0.8f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (file.isDirectory) Icons.Filled.Folder else Icons.Filled.Info,
                            contentDescription = null,
                            tint = NovaPalette.Amber,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaPalette.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (file.isDirectory) "目录" else humanSize(file.length()),
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaPalette.TextMuted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalAppContent(profile: VmProfile, sharedDir: File?) {
    val lines = remember {
        mutableStateListOf(
            "NovA VM 虚拟终端 · Android 14 (API 34)",
            "输入 help 查看内置指令，快捷芯片可直接执行。"
        )
    }
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }

    val submit: (String) -> Unit = { raw ->
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) {
            lines += "novavm:/ $trimmed"
            val output = VirtualShellInterpreter.execute(trimmed, profile, sharedDir)
            when {
                output == VirtualShellInterpreter.CLEAR_SENTINEL -> lines.clear()
                output.isNotEmpty() -> output.split("\n").forEach { lines += it }
            }
        }
    }

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.size - 1)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF060B12))
                .border(1.dp, NovaPalette.Border, RoundedCornerShape(14.dp))
                .padding(12.dp)
        ) {
            items(lines) { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    ),
                    color = if (line.startsWith("novavm:/")) {
                        NovaPalette.Cyan
                    } else {
                        NovaPalette.TextPrimary
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("uname -a", "id", "getprop", "ls", "gps", "battery", "help").forEach { chip ->
                CommandChip(label = chip, onClick = { submit(chip) })
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = {
                Text(
                    text = "输入指令，例如 getprop ro.product.model",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.TextMuted
                )
            },
            textStyle = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                color = NovaPalette.TextPrimary
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    submit(input)
                    input = ""
                }
            ),
            trailingIcon = {
                IconButton(
                    onClick = {
                        submit(input)
                        input = ""
                    }
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = "执行",
                        tint = NovaPalette.Cyan
                    )
                }
            }
        )
    }
}

@Composable
private fun CommandChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(NovaPalette.SurfaceMuted)
            .border(1.dp, NovaPalette.Border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = NovaPalette.TextSecondary
        )
    }
}

@Composable
private fun GpsAppContent(
    profile: VmProfile,
    onToggleGpsJoystick: () -> Unit,
    onOpenMapPicker: () -> Unit
) {
    val location = profile.virtualLocation
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(
                    if (location.enabled) {
                        NovaPalette.Cyan.copy(alpha = 0.10f)
                    } else {
                        NovaPalette.Surface.copy(alpha = 0.8f)
                    }
                )
                .border(
                    1.dp,
                    if (location.enabled) NovaPalette.Cyan.copy(alpha = 0.4f) else NovaPalette.Border,
                    RoundedCornerShape(16.dp)
                )
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Place,
                contentDescription = null,
                tint = if (location.enabled) NovaPalette.Cyan else NovaPalette.TextMuted
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = if (location.enabled) "虚拟定位运行中" else "虚拟定位未开启",
                    style = MaterialTheme.typography.titleSmall,
                    color = NovaPalette.TextPrimary
                )
                Text(
                    text = if (location.enabled) {
                        "已向客户机注入 NMEA 与 persist.novavm.gps.*"
                    } else {
                        "开启后客户机看到的就是这里的坐标"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.TextMuted
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        SectionTitle(text = "当前位置")
        InfoRow(label = "城市", value = location.presetName.ifBlank { "未命名坐标点" })
        InfoRow(label = "纬度", value = formatCoord(location.latitude))
        InfoRow(label = "经度", value = formatCoord(location.longitude))
        InfoRow(label = "海拔", value = "${trimFloat(location.altitude, 1)} m")
        InfoRow(label = "速度", value = "${trimFloat(location.speedMps.toDouble(), 2)} m/s")
        InfoRow(label = "方位角", value = "${trimFloat(location.bearingDegrees.toDouble(), 1)}°")
        InfoRow(label = "精度", value = "±${trimFloat(location.accuracyMeters.toDouble(), 1)} m")
        InfoRow(label = "模式", value = locationModeLabel(location.mode))
        InfoRow(label = "路线点", value = "${location.routeWaypoints.size} 个")
        Spacer(modifier = Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(
                text = "打开悬浮摇杆",
                icon = Icons.Filled.PlayArrow,
                modifier = Modifier.weight(1f),
                onClick = onToggleGpsJoystick
            )
            SecondaryButton(
                text = "前往地图选点",
                icon = Icons.Filled.Place,
                modifier = Modifier.weight(1f),
                onClick = onOpenMapPicker
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun AppsAppContent(stagedApks: List<String>, onOpenHostTransfer: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            text = "已暂存 ${stagedApks.size} 个 APK",
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.height(12.dp))
        if (stagedApks.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.Apps,
                title = "还没有导入任何本机应用",
                description = "通过宿主「导入本机应用」或「推送 APK」把应用放进沙盒，这里会实时列出。",
                actionText = "去导入更多本机应用",
                onAction = onOpenHostTransfer
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(stagedApks) { apk ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NovaPalette.Surface.copy(alpha = 0.8f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(Brush.linearGradient(appGradient(VirtualAppId.APPS))),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Apps,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = apkName(apk),
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaPalette.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "已暂存 · 待安装到虚拟系统",
                                style = MaterialTheme.typography.labelSmall,
                                color = NovaPalette.TextMuted
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "已暂存",
                            tint = NovaPalette.Emerald,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            PrimaryButton(
                text = "去导入更多本机应用",
                icon = Icons.Filled.Add,
                onClick = onOpenHostTransfer
            )
        }
    }
}

@Composable
private fun RuntimeGuideContent(onOpenHostRoms: () -> Unit, onSwitchToConsole: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(NovaPalette.Emerald.copy(alpha = 0.10f))
                .border(1.dp, NovaPalette.Emerald.copy(alpha = 0.32f), RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Column {
                Text(
                    text = "当前：免镜像交互式虚拟桌面",
                    style = MaterialTheme.typography.titleSmall,
                    color = NovaPalette.Emerald
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "这个桌面由 NovA VM 自身绘制，不需要下载任何 ROM 就能演示身份伪装、" +
                        "虚拟定位、共享目录与终端交互，启动是毫秒级的。",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaPalette.TextSecondary
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        SectionTitle(text = "想要完整系统？")
        Text(
            text = "如果需要运行完整的 Linux / Android-x86 内核系统（真正的 QEMU 客户机，" +
                "可以安装 APK、跑原生二进制、开 ADB 调试），请前往镜像库导入 QEMU 可执行文件与 ROM 镜像，" +
                "启动后从「引导控制台」切到实时画面。",
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.height(12.dp))
        GuideBullet("1. 在「镜像库」下载对应的 QEMU 二进制与 ROM（aarch64 / x86_64 自动匹配）。")
        GuideBullet("2. 回到虚拟机详情页点击「启动」，等待内核与 Android 引导完成。")
        GuideBullet("3. 引导日志可在「引导控制台」实时查看；失败时按提示补齐镜像。")
        GuideBullet("4. 启动成功后，虚拟桌面的身份伪装 / 定位 / Root 配置会自动注入客户机。")
        Spacer(modifier = Modifier.height(18.dp))
        PrimaryButton(
            text = "前往镜像库导入 QEMU 与 ROM",
            icon = Icons.Filled.Storage,
            onClick = onOpenHostRoms
        )
        Spacer(modifier = Modifier.height(10.dp))
        SecondaryButton(
            text = "查看引导控制台日志",
            icon = Icons.Filled.Terminal,
            onClick = onSwitchToConsole
        )
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun GuideBullet(text: String) {
    Row(
        modifier = Modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(5.dp)
                .clip(CircleShape)
                .background(NovaPalette.Cyan)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextSecondary
        )
    }
}

// endregion

// region 多任务最近应用

@Composable
private fun RecentsOverlay(
    recentApps: List<VirtualAppId>,
    onOpen: (VirtualAppId) -> Unit,
    onClose: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE6050A12))
            .clickable(onClick = onClose)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "最近任务",
                    style = MaterialTheme.typography.titleMedium,
                    color = NovaPalette.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(NovaPalette.Coral.copy(alpha = 0.14f))
                        .clickable(onClick = onClose)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "清空最近任务",
                        tint = NovaPalette.Coral,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "清空",
                        style = MaterialTheme.typography.labelSmall,
                        color = NovaPalette.Coral
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            if (recentApps.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "暂无最近使用的应用",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NovaPalette.TextMuted
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(recentApps.distinct()) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(NovaPalette.Surface)
                                .border(1.dp, NovaPalette.Border, RoundedCornerShape(16.dp))
                                .clickable { onOpen(app) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(Brush.linearGradient(appGradient(app))),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = appIcon(app),
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = appLabel(app),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = NovaPalette.TextPrimary
                                )
                                Text(
                                    text = appSubtitle(app),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NovaPalette.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "切换",
                                style = MaterialTheme.typography.labelSmall,
                                color = NovaPalette.Cyan
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .width(120.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(NovaPalette.Border)
                )
            }
        }
    }
}

// endregion

// region 通用小组件

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = NovaPalette.Cyan,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun InfoRow(label: String, value: String, monospace: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextMuted,
            modifier = Modifier.width(96.dp)
        )
        Text(
            text = value,
            style = if (monospace) {
                MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            } else {
                MaterialTheme.typography.bodySmall
            },
            color = NovaPalette.TextPrimary,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun EmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    actionText: String,
    onAction: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(NovaPalette.SurfaceMuted),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = NovaPalette.TextMuted,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = NovaPalette.TextPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextMuted,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        PrimaryButton(text = actionText, icon = Icons.Filled.Add, onClick = onAction)
    }
}

@Composable
private fun PillButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(NovaPalette.Cyan.copy(alpha = 0.14f))
            .border(1.dp, NovaPalette.Cyan.copy(alpha = 0.45f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = NovaPalette.Cyan,
            maxLines = 1
        )
    }
}

@Composable
private fun PrimaryButton(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(NovaPalette.Cyan, NovaPalette.CyanDark)))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(0xFF04121C),
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = Color(0xFF04121C),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SecondaryButton(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(NovaPalette.SurfaceMuted)
            .border(1.dp, NovaPalette.Border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = NovaPalette.TextSecondary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = NovaPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// endregion

// region 工具函数

@Composable
private fun rememberClockText(): String {
    var text by remember { mutableStateOf(clockText()) }
    LaunchedEffect(Unit) {
        while (true) {
            text = clockText()
            delay(1_000L)
        }
    }
    return text
}

private fun clockText(): String =
    SimpleDateFormat("HH:mm", Locale.US).format(Date())

private fun formatCoord(value: Double): String =
    String.format(Locale.US, "%.6f", value)

private fun trimFloat(value: Double, digits: Int): String =
    String.format(Locale.US, "%.${digits}f", value)

private fun locationModeLabel(mode: VirtualLocationMode): String = when (mode) {
    VirtualLocationMode.STATIC -> "静止（STATIC）"
    VirtualLocationMode.ROUTE_WALK -> "路线巡游（ROUTE_WALK）"
    VirtualLocationMode.JOYSTICK -> "摇杆操控（JOYSTICK）"
}

private fun apkName(apk: String): String =
    apk.substringAfterLast('/').ifBlank { apk }

private fun humanSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L ->
        String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

// endregion
