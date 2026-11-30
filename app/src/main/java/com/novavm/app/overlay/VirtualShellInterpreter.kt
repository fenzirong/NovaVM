package com.novavm.app.overlay

import com.novavm.app.data.VirtualLocationMode
import com.novavm.app.data.VmArchitecture
import com.novavm.app.data.VmProfile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovA VM 虚拟桌面的内置 Android Shell 解释器。
 *
 * 设计约束：
 * 1. 纯 Kotlin / JVM 实现，**不依赖任何 Android 框架类**，因此可以直接在
 *    `src/test` 的 JUnit 用例里执行（见 `VirtualShellInterpreterTest`）。
 * 2. 所有输出都从 [VmProfile] 派生：机型、指纹、RAM、电量、虚拟定位等，
 *    保证「虚拟桌面终端里看到的世界」与宿主机上配置的虚拟机完全一致。
 * 3. 只有 `ls` 会触碰真实文件系统，且仅限调用方显式传入的 [File] 共享目录
 *    （对应客户机里的 `/mnt/novavm_share` 挂载点）。
 */
object VirtualShellInterpreter {

    /** 终端收到该哨兵值时应清空回显缓冲，而不是把字符串打印出来。 */
    const val CLEAR_SENTINEL: String = "__CLEAR__"

    /** 客户机内部看到的共享目录挂载点。 */
    const val SHARE_MOUNT_PATH: String = "/mnt/novavm_share"

    private const val KERNEL_RELEASE_ARM64 = "5.15.104-android14-11-g4c1d8a2f9b07"
    private const val KERNEL_RELEASE_X86_64 = "6.1.25-android14-11-g9d2a7f41c6e8"
    private const val ANDROID_RELEASE = "14"
    private const val ANDROID_SDK = "34"

    private const val ROOT_ID_LINE: String =
        "uid=0(root) gid=0(root) groups=0(root) context=u:r:magisk:s0"

    private const val SHELL_ID_LINE: String =
        "uid=2000(shell) gid=2000(shell) groups=2000(shell),1004(input),1007(log)," +
            "1011(adb),1015(sdcard_rw),1028(sdcard_r),3001(net_bt_admin),3002(net_bt)," +
            "3003(inet),3006(net_bw_stats),3009(readproc),3011(uhid) context=u:r:shell:s0"

    private val WHITESPACE = Regex("\\s+")

    /**
     * 执行一条客户机指令并返回终端的字符输出。
     *
     * @param command 用户输入的整行指令，允许前后空白。
     * @param profile 当前虚拟机的配置，所有身份/硬件信息都从这里读取。
     * @param sharedDir 宿主机上真实的共享目录；为 null 表示未挂载。
     * @return 终端应展示的文本；[CLEAR_SENTINEL] 表示清屏；空指令返回空串。
     */
    fun execute(command: String, profile: VmProfile, sharedDir: File? = null): String {
        val raw = command.trim()
        if (raw.isEmpty()) return ""
        val tokens = raw.split(WHITESPACE)
        val name = tokens.first()
        val args = tokens.drop(1)
        return when (name) {
            "help", "--help", "-h" -> helpText()
            "uname" -> uname(args, profile)
            "id", "whoami" -> idLine(profile)
            "getprop" -> getprop(args, profile)
            "ls", "ll", "dir" -> listShared(rawName = name, args = args, sharedDir = sharedDir)
            "gps", "location" -> gpsStatus(profile)
            "free" -> freeStatus(args, profile)
            "battery" -> batteryStatus(profile)
            "dumpsys" -> if (args.firstOrNull() == "battery") {
                batteryStatus(profile)
            } else {
                notFound(name)
            }
            "clear", "cls" -> CLEAR_SENTINEL
            "pwd" -> SHARE_MOUNT_PATH
            "date" -> dateLine()
            "uptime" -> uptimeLine(profile)
            "df" -> diskUsage(args, profile)
            "ps" -> processList(profile)
            "echo" -> args.joinToString(" ")
            "wm" -> windowSize(args, profile)
            "su" -> suResult(profile)
            "exit", "logout" -> "会话已结束，点击左上角返回键回到虚拟桌面。"
            else -> notFound(name)
        }
    }

    // region 内置指令实现

    private fun helpText(): String = buildString {
        appendLine("NovA VM 虚拟 Android Shell（内置指令）")
        appendLine("  help          显示这份帮助")
        appendLine("  uname [-a]    打印内核信息（架构取自虚拟机配置）")
        appendLine("  id / whoami   打印当前用户身份")
        appendLine("  getprop [键]  打印系统属性；不带参数时列出全部属性")
        appendLine("  ls [-l] [路径] 列出 $SHARE_MOUNT_PATH 共享目录中的文件")
        appendLine("  gps           打印当前虚拟定位状态")
        appendLine("  free [-m]     打印虚拟机内存占用（按配置 RAM 换算）")
        appendLine("  battery       打印虚拟电池状态")
        appendLine("  clear         清空终端输出")
        append("提示：该 Shell 运行在 NovA VM 虚拟桌面层，不会改动真实手机的系统。")
    }

    private fun uname(args: List<String>, profile: VmProfile): String {
        val machine = machineOf(profile.architecture)
        val release = releaseOf(profile.architecture)
        val flags = args.firstOrNull { it.startsWith("-") }?.drop(1).orEmpty()
        if (args.none { it.startsWith("-") }) return "Linux"
        if (flags.isEmpty() || 'a' in flags || "all" in args) {
            return "Linux localhost $release #1 SMP PREEMPT Tue Feb 6 09:42:11 UTC 2024 " +
                "$machine Toybox"
        }
        val parts = mutableListOf<String>()
        if ('s' in flags) parts += "Linux"
        if ('n' in flags) parts += "localhost"
        if ('r' in flags) parts += release
        if ('v' in flags) parts += "#1 SMP PREEMPT Tue Feb 6 09:42:11 UTC 2024"
        if ('m' in flags) parts += machine
        if ('o' in flags) parts += "Toybox"
        return if (parts.isEmpty()) "Linux" else parts.joinToString(" ")
    }

    /**
     * `id` 与 `whoami` 共用同一行身份输出：Root 开启时为 `uid=0(root)`，
     * 否则为 `uid=2000(shell)`（与 `su` 的可用性保持一致）。
     */
    private fun idLine(profile: VmProfile): String =
        if (profile.rootXposed.rootEnabled) ROOT_ID_LINE else SHELL_ID_LINE

    private fun getprop(args: List<String>, profile: VmProfile): String {
        val props = properties(profile)
        val key = args.firstOrNull()?.trim()
        if (key.isNullOrEmpty()) {
            return props.entries.joinToString("\n") { "[${it.key}]: [${it.value}]" }
        }
        // 真实 getprop 对未知键打印空行，这里保持一致。
        return props[key] ?: ""
    }

    private fun properties(profile: VmProfile): LinkedHashMap<String, String> {
        val spoof = profile.deviceSpoof
        val loc = profile.virtualLocation
        val identity = profile.extendedIdentity
        val incremental = spoof.buildFingerprint.substringAfterLast('/').substringBefore(':')
        val map = LinkedHashMap<String, String>(40)
        map["ro.product.model"] = spoof.model
        map["ro.product.brand"] = spoof.brand
        map["ro.product.manufacturer"] = spoof.manufacturer
        map["ro.product.device"] = spoof.device
        map["ro.product.board"] = spoof.board
        map["ro.product.name"] = if (spoof.device.isBlank()) spoof.brand else spoof.device
        map["ro.product.cpu.abi"] = profile.architecture.abiLabel
        map["ro.product.cpu.abilist"] = if (profile.architecture == VmArchitecture.ARM64) {
            "arm64-v8a,armeabi-v7a,armeabi"
        } else {
            "x86_64,x86"
        }
        map["ro.build.fingerprint"] = spoof.buildFingerprint
        map["ro.build.version.release"] = ANDROID_RELEASE
        map["ro.build.version.sdk"] = ANDROID_SDK
        map["ro.build.version.incremental"] = if (incremental.isBlank()) "0" else incremental
        map["ro.build.version.security_patch"] = "2024-02-05"
        map["ro.build.type"] = "user"
        map["ro.build.tags"] = "release-keys"
        map["ro.build.date.utc"] = "1707212531"
        map["ro.serialno"] = identity.serialNumber.ifBlank { "unknown" }
        map["ro.hardware"] = if (profile.architecture == VmArchitecture.ARM64) "qcom" else "ranchu"
        map["ro.boot.qemu"] = "1"
        map["ro.debuggable"] = if (profile.rootXposed.rootEnabled) "1" else "0"
        map["ro.secure"] = if (profile.rootXposed.rootEnabled) "0" else "1"
        map["gsm.operator.alpha"] = identity.carrierName.ifBlank { "NovA VM" }
        map["gsm.sim.operator.alpha"] = identity.carrierName.ifBlank { "NovA VM" }
        map["gsm.operator.numeric"] = identity.mccMnc
        map["net.hostname"] = "novavm-" + spoof.device.ifBlank { "guest" }
        map["persist.sys.timezone"] = "Asia/Shanghai"
        map["persist.novavm.root"] = if (profile.rootXposed.rootEnabled) "1" else "0"
        map["persist.novavm.xposed"] = if (profile.rootXposed.xposedEnabled) "1" else "0"
        map["persist.novavm.gms"] = if (profile.gms.enabled) "1" else "0"
        map["persist.novavm.arch"] = profile.architecture.name
        map["persist.novavm.ram_mb"] = profile.hardware.ramMb.toString()
        map["persist.novavm.imei"] = spoof.imei
        map["persist.novavm.android_id"] = spoof.androidId
        map["persist.novavm.gps.enabled"] = if (loc.enabled) "1" else "0"
        map["persist.novavm.gps.city"] = loc.presetName
        map["persist.novavm.gps.lat"] = decimal(loc.latitude, 6)
        map["persist.novavm.gps.lon"] = decimal(loc.longitude, 6)
        map["persist.novavm.gps.alt"] = decimal(loc.altitude, 1)
        map["persist.novavm.gps.mode"] = loc.mode.name
        return map
    }

    private fun listShared(rawName: String, args: List<String>, sharedDir: File?): String {
        val longFormat = rawName == "ll" || args.any { it.startsWith("-") && 'l' in it }
        val requested = args.firstOrNull { !it.startsWith("-") }
        val target: File? = when {
            requested == null -> sharedDir
            requested.trimEnd('/') == SHARE_MOUNT_PATH -> sharedDir
            else -> null
        }
        if (target == null) {
            return if (requested == null) {
                "ls: $SHARE_MOUNT_PATH: 共享目录未挂载（请先在宿主机「文件互传」中导入文件）"
            } else {
                "ls: $requested: 没有那个文件或目录"
            }
        }
        if (!target.exists()) {
            return "ls: $SHARE_MOUNT_PATH: 共享目录不可用（$SHARE_MOUNT_PATH）"
        }
        if (target.isFile) {
            return if (longFormat) longLine(target) else target.name
        }
        val entries = target.listFiles()
            ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
            .orEmpty()
        if (entries.isEmpty()) return ""
        return if (longFormat) {
            entries.joinToString("\n") { longLine(it) }
        } else {
            entries.joinToString("\n") { it.name }
        }
    }

    private fun longLine(file: File): String {
        val permissions = if (file.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
        val size = if (file.isDirectory) 4096L else file.length()
        return "$permissions root root " + String.format(Locale.US, "%10d", size) + " " + file.name
    }

    private fun gpsStatus(profile: VmProfile): String {
        val loc = profile.virtualLocation
        return buildString {
            appendLine("虚拟定位：${if (loc.enabled) "已开启" else "未开启"}")
            appendLine("城市：${loc.presetName.ifBlank { "未命名坐标点" }}")
            appendLine("纬度：${decimal(loc.latitude, 6)}")
            appendLine("经度：${decimal(loc.longitude, 6)}")
            appendLine("海拔：${decimal(loc.altitude, 1)} m")
            appendLine("速度：${decimal(loc.speedMps.toDouble(), 2)} m/s")
            appendLine("方位角：${decimal(loc.bearingDegrees.toDouble(), 1)}°")
            appendLine("精度：±${decimal(loc.accuracyMeters.toDouble(), 1)} m")
            appendLine("模式：${locationModeLabel(loc.mode)}")
            append("抖动：${if (loc.jitterEnabled) "开启" else "关闭"}")
        }
    }

    private fun freeStatus(args: List<String>, profile: VmProfile): String {
        val inMegabytes = args.any { it == "-m" || it == "-M" || it == "--mega" }
        val multiplier = if (inMegabytes) 1L else 1024L
        val total = profile.hardware.ramMb.toLong() * multiplier
        val buffers = total * 3 / 100
        val cached = total * 11 / 100
        val used = total * 46 / 100
        val shared = total * 2 / 100
        val freeMem = (total - used - buffers - cached).coerceAtLeast(0)
        val header = "             total         used         free       shared      buffers"
        val mem = "Mem:     " + cell(total) + cell(used) + cell(freeMem) + cell(shared) + cell(buffers)
        val cacheLine =
            "-/+ buffers/cache: " + cell(used - buffers - cached) + cell(freeMem + buffers + cached)
        val swap = "Swap:    " + cell(0L) + cell(0L) + cell(0L)
        return listOf(header, mem, cacheLine, swap).joinToString("\n")
    }

    private fun batteryStatus(profile: VmProfile): String {
        val sensors = profile.sensors
        val override = sensors.batteryOverrideEnabled
        val level = if (override) sensors.batteryLevel.coerceIn(0, 100) else 100
        val charging = override && sensors.batteryCharging
        val voltage = 3.70 + level * 0.005
        return buildString {
            appendLine("当前电量: $level%")
            appendLine("充电状态: ${if (charging) "充电中" else "未充电"}")
            appendLine("电池温度: ${decimal(sensors.batteryTempC.toDouble(), 1)}°C")
            appendLine("电池电压: ${decimal(voltage, 2)} V")
            appendLine("电池健康: 良好")
            appendLine("电池技术: Li-ion")
            append("覆盖模式: ${if (override) "已启用虚拟电量" else "未启用（回落到默认满电）"}")
        }
    }

    private fun dateLine(): String {
        val formatter = SimpleDateFormat("EEE MMM d HH:mm:ss z yyyy", Locale.US)
        return formatter.format(Date())
    }

    private fun uptimeLine(profile: VmProfile): String {
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.US)
        val cores = profile.hardware.cpuCores
        return " ${formatter.format(Date())} up 3:12, 0 users, load average: " +
            "${decimal(0.31 + cores * 0.02, 2)}, ${decimal(0.24 + cores * 0.01, 2)}, 0.18"
    }

    private fun diskUsage(args: List<String>, profile: VmProfile): String {
        val human = args.any { it == "-h" }
        val totalKb = profile.hardware.diskSizeGb.toLong() * 1024L * 1024L
        val systemKb = totalKb / 8
        val dataKb = totalKb - systemKb
        val dataUsed = dataKb * 38 / 100
        val systemUsed = systemKb * 71 / 100
        return if (human) {
            listOf(
                "Filesystem       Size  Used Avail Use% Mounted on",
                "tmpfs           " + sizeGb(systemKb) + " " + sizeGb(systemUsed) + " " +
                    sizeGb(systemKb - systemUsed) + "  71% /system",
                "/dev/block/dm-4 " + sizeGb(dataKb) + " " + sizeGb(dataUsed) + " " +
                    sizeGb(dataKb - dataUsed) + "  38% /data",
                "sdcardfs        " + sizeGb(dataKb) + " " + sizeGb(dataUsed) + " " +
                    sizeGb(dataKb - dataUsed) + "  38% /storage/emulated"
            ).joinToString("\n")
        } else {
            listOf(
                "Filesystem       1K-blocks        Used   Available Use% Mounted on",
                "tmpfs            " + cell(systemKb) + cell(systemUsed) +
                    cell(systemKb - systemUsed) + cell(71L) + " /system",
                "/dev/block/dm-4   " + cell(dataKb) + cell(dataUsed) +
                    cell(dataKb - dataUsed) + cell(38L) + " /data",
                "sdcardfs         " + cell(dataKb) + cell(dataUsed) +
                    cell(dataKb - dataUsed) + cell(38L) + " /storage/emulated"
            ).joinToString("\n")
        }
    }

    private fun processList(profile: VmProfile): String {
        val binary = if (profile.architecture == VmArchitecture.ARM64) "aarch64" else "x86_64"
        val rows = mutableListOf(
            "USER      PID   PPID  TIME     NAME",
            "root        1      0  0:00:12 init",
            "root      312      1  0:00:04 zygote64",
            "system    845    312  0:01:37 system_server"
        )
        if (profile.gms.enabled) {
            rows += "u0_a34   1512    845  0:00:41 com.google.android.gms.persistent"
        }
        rows += "u0_a12   1930    845  0:00:26 com.android.systemui"
        rows += "shell    2411   1930  0:00:03 ${profile.displayName}-shell"
        rows += "root     ${2480 + profile.hardware.cpuCores}      1  0:00:09 qemu-system-$binary"
        return rows.joinToString("\n")
    }

    private fun windowSize(args: List<String>, profile: VmProfile): String {
        val hardware = profile.hardware
        return when (args.firstOrNull()) {
            "size" -> "Physical size: ${hardware.width}x${hardware.height}"
            "density" -> "Physical density: ${hardware.dpi}"
            else -> "用法: wm size | wm density"
        }
    }

    private fun suResult(profile: VmProfile): String =
        if (profile.rootXposed.rootEnabled) {
            val magiskMode = if (profile.rootXposed.magiskHideEnabled) "隐藏" else "普通"
            "su: 已切换为 root（NovA VM 虚拟 root，Magisk 模式=$magiskMode）"
        } else {
            "su: 权限被拒绝（当前虚拟机未启用 Root，可在「系统设置 → Root」中开启）"
        }

    private fun notFound(name: String): String =
        "sh: $name: 未找到命令（输入 help 查看可用指令）"

    // endregion

    // region 格式化工具

    private fun machineOf(architecture: VmArchitecture): String = when (architecture) {
        VmArchitecture.ARM64 -> "aarch64"
        VmArchitecture.X86_64 -> "x86_64"
    }

    private fun releaseOf(architecture: VmArchitecture): String = when (architecture) {
        VmArchitecture.ARM64 -> KERNEL_RELEASE_ARM64
        VmArchitecture.X86_64 -> KERNEL_RELEASE_X86_64
    }

    private fun locationModeLabel(mode: VirtualLocationMode): String = when (mode) {
        VirtualLocationMode.STATIC -> "静止（STATIC）"
        VirtualLocationMode.ROUTE_WALK -> "路线巡游（ROUTE_WALK）"
        VirtualLocationMode.JOYSTICK -> "摇杆操控（JOYSTICK）"
    }

    private fun decimal(value: Double, digits: Int): String =
        String.format(Locale.US, "%.${digits}f", value)

    private fun cell(value: Long): String = String.format(Locale.US, "%13d", value)

    private fun sizeGb(kilobytes: Long): String {
        val megabytes = kilobytes / 1024.0
        return if (megabytes >= 1024.0) {
            String.format(Locale.US, "%.1fG", megabytes / 1024.0)
        } else {
            String.format(Locale.US, "%.0fM", megabytes)
        }
    }

    // endregion
}
