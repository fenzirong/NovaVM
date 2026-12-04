package com.novavm.app.engine

import java.io.File

/**
 * 运行时组件的种类：两个 QEMU 模拟器、UEFI 固件、以及把多个程序打在一起的运行时包。
 */
enum class RuntimeAssetKind { QEMU_AARCH64, QEMU_X86_64, UEFI_FIRMWARE, RUNTIME_BUNDLE }

/**
 * 一条可下载的运行时组件。
 *
 * [targetFileName] 是落盘后的文件名：单文件组件必须命中 [RuntimeSetupManager.ALLOWED_NAMES]；
 * [isArchive] 为 `true` 的压缩包交给 [RuntimeSetupManager.importRuntimeArchive] 逐条目挑选，
 * 因此包名可以随意（压缩包内部仍会被白名单过滤）。
 */
data class RuntimePackageItem(
    val id: String,
    val name: String,
    val version: String,
    val kind: RuntimeAssetKind,
    val targetFileName: String,
    val description: String,
    val downloadUrl: String,
    val mirrorUrl: String = "",
    val approxSizeMb: Int,
    val isArchive: Boolean = false
) {

    /** 是否是需要解包的压缩运行时包。 */
    val isBundle: Boolean
        get() = isArchive

    /** 供界面展示的体积文案。 */
    val approxSizeLabel: String
        get() = "$approxSizeMb MB"

    /** 是否有备用镜像。 */
    val hasMirror: Boolean
        get() = mirrorUrl.isNotBlank()
}

/**
 * 扫描本地目录时发现的一个候选组件文件。
 *
 * [targetName] 取的是文件名本身，可直接喂给 [RuntimeSetupManager.importBinary]。
 */
data class DiscoveredRuntimeFile(
    val file: File,
    val targetName: String,
    val sizeBytes: Long
) {

    /** 是否属于可执行程序（否则视为固件）。 */
    val isExecutable: Boolean
        get() = targetName in RuntimeSetupManager.EXECUTABLE_NAMES

    /** 供界面展示的体积文案。 */
    val sizeLabel: String
        get() = when {
            sizeBytes < 1024L -> "$sizeBytes B"
            sizeBytes < 1024L * 1024L -> "${sizeBytes / 1024L} KB"
            else -> "${sizeBytes / (1024L * 1024L)} MB"
        }
}

/**
 * 运行时组件目录（策展数据）+ 本地已有二进制的扫描器。
 *
 * 下载成功后统一交给 [RuntimeSetupManager] 写入：
 * ```
 * <rootDir>/runtime/
 *   bin/        qemu-system-aarch64 / qemu-system-x86_64 / qemu-img
 *   firmware/   edk2-aarch64-code.fd
 * ```
 *
 * 这里刻意不依赖 Android：所有 URL、描述、扫描逻辑都是纯 JVM 行为，
 * 单元测试可以直接在临时目录上跑。
 */
object RuntimeCatalog {

    // ------------------------------------------------------------ 目录数据

    /**
     * 策展的运行时/固件清单。
     *
     * 顺序即界面展示顺序：先固件（体积小、装完立刻能看到“固件就绪”），再整包运行时。
     */
    val items: List<RuntimePackageItem> = listOf(
        RuntimePackageItem(
            id = "uefi-edk2-aarch64",
            name = "UEFI ARM64 引导固件",
            version = "EDK2 nightly (AArch64 QEMU_EFI)",
            kind = RuntimeAssetKind.UEFI_FIRMWARE,
            targetFileName = RuntimeSetupManager.UEFI_AARCH64,
            description = "AArch64 虚拟机进入引导界面所必需的 UEFI 固件（EDK2）。" +
                "下载后由运行时安装器写入 runtime/firmware/edk2-aarch64-code.fd，" +
                "缺少它 ARM64 虚拟机只会黑屏停住，无法加载内核。" +
                "主链接是可直接导入的 .fd 二进制（约 2 MB，edk2-nightly 每日构建）；" +
                "备用镜像是 QEMU 官方仓库里的同名 bz2 压缩版，需要先解压再导入。",
            downloadUrl = "https://retrage.github.io/edk2-nightly/bin/RELEASEAARCH64_QEMU_EFI.fd",
            mirrorUrl = "https://raw.githubusercontent.com/qemu/qemu/master/pc-bios/edk2-aarch64-code.fd.bz2",
            approxSizeMb = 2,
            isArchive = false
        ),
        RuntimePackageItem(
            id = "termux-qemu-aarch64",
            name = "Termux QEMU ARM64 组件",
            version = "qemu-system-aarch64-headless 11.1.4",
            kind = RuntimeAssetKind.RUNTIME_BUNDLE,
            targetFileName = "qemu-system-aarch64-headless.deb",
            description = "Termux 官方源里的 qemu-system-aarch64-headless 安装包，" +
                "解开后 usr/bin 下就是 qemu-system-aarch64 这个 ELF 可执行文件，" +
                "由运行时安装器按白名单挑出来写入 runtime/bin/ 并补齐可执行权限。" +
                "同架构的 qemu-system-x86_64 请选下面那条，qemu-img 则来自同源的 qemu-utils（见文末指南），" +
                "三个程序凑齐后 ARM64 与 x86_64 虚拟机都能启动。约 32 MB。",
            downloadUrl = "https://mirrors.ustc.edu.cn/termux/apt/termux-main/pool/main/q/qemu-system-aarch64-headless/qemu-system-aarch64-headless_1%3a11.1.4_aarch64.deb",
            mirrorUrl = "https://packages.termux.dev/apt/termux-main/pool/main/q/qemu-system-aarch64-headless/qemu-system-aarch64-headless_1%3a11.1.4_aarch64.deb",
            approxSizeMb = 32,
            isArchive = true
        ),
        RuntimePackageItem(
            id = "termux-qemu-x86-64",
            name = "Termux QEMU x86_64 组件",
            version = "qemu-system-x86-64-headless 11.1.4",
            kind = RuntimeAssetKind.RUNTIME_BUNDLE,
            targetFileName = "qemu-system-x86-64-headless.deb",
            description = "Termux 官方源里的 qemu-system-x86-64-headless 安装包，" +
                "解开后 usr/bin 下的 qemu-system-x86_64 就是 x86_64 客户机所需的 ELF 程序，" +
                "在 ARM64 手机上属于跨架构软件模拟，启动比 aarch64 客户机慢一些但完全可用。" +
                "同样由安装器按白名单挑出写入 runtime/bin/。约 30 MB。",
            downloadUrl = "https://mirrors.ustc.edu.cn/termux/apt/termux-main/pool/main/q/qemu-system-x86-64-headless/qemu-system-x86-64-headless_1%3a11.1.4_aarch64.deb",
            mirrorUrl = "https://packages.termux.dev/apt/termux-main/pool/main/q/qemu-system-x86-64-headless/qemu-system-x86-64-headless_1%3a11.1.4_aarch64.deb",
            approxSizeMb = 30,
            isArchive = true
        )
    )

    /**
     * 手动从 Termux 取二进制的完整步骤，界面里原样展示（等宽字体）。
     */
    val termuxInstallGuide: String = """
        # 1. 安装 QEMU 组件（Termux 官方源，无需 root）
        pkg update
        pkg install qemu-system-aarch64-headless qemu-system-x86-64-headless qemu-utils

        # 2. 确认三个程序都在
        ls -l ${'$'}PREFIX/bin/qemu-system-aarch64 \
              ${'$'}PREFIX/bin/qemu-system-x86_64 \
              ${'$'}PREFIX/bin/qemu-img

        # 3. 复制到共享目录，方便在应用内导入
        cp ${'$'}PREFIX/bin/qemu-system-aarch64 \
           ${'$'}PREFIX/bin/qemu-system-x86_64 \
           ${'$'}PREFIX/bin/qemu-img /sdcard/Download/

        # 4. 回到 NovaVM：运行时安装 → 扫描下载目录 → 导入
        #    应用会校验 ELF 头，并把文件写进 runtime/bin/
    """.trimIndent()

    // -------------------------------------------------------------- 查询

    /** 按 id 取一条目录项。 */
    fun itemById(id: String): RuntimePackageItem? = items.firstOrNull { it.id == id }

    /** 全部可下载项（当前与 [items] 一致，保留以表达语义）。 */
    val downloadItems: List<RuntimePackageItem>
        get() = items

    /** 清单总下载体积（MB），用于界面上的“全部下载”提示。 */
    val totalApproxSizeMb: Int
        get() = items.sumOf { it.approxSizeMb }

    /** 种类的中文文案。 */
    fun kindLabel(kind: RuntimeAssetKind): String = when (kind) {
        RuntimeAssetKind.QEMU_AARCH64 -> "QEMU ARM64 模拟器"
        RuntimeAssetKind.QEMU_X86_64 -> "QEMU x86_64 模拟器"
        RuntimeAssetKind.UEFI_FIRMWARE -> "UEFI 固件"
        RuntimeAssetKind.RUNTIME_BUNDLE -> "运行时包"
    }

    // -------------------------------------------------------------- 扫描

    /** 单次扫描返回的候选上限，避免把下载目录里上千个文件全塞给界面。 */
    const val MAX_SCAN_RESULTS: Int = 32

    /**
     * 每个搜索目录向下递归的层数。
     *
     * 1 = 只看目录本身；3 = 目录本身 + 两层子目录（足以覆盖 `Download/qemu/bin/` 这种解包结构）。
     */
    const val MAX_SCAN_DEPTH: Int = 3

    /**
     * 纯校验用的 [RuntimeSetupManager] 实例。
     *
     * 只借它的 [RuntimeSetupManager.isValidElfBinary] 读文件头魔数，
     * 不会创建任何目录，也不会碰 rootDir 下的内容。
     */
    private val elfVerifier: RuntimeSetupManager by lazy {
        val probeRoot = File(System.getProperty("java.io.tmpdir") ?: ".", "novavm-elf-probe")
        RuntimeSetupManager(probeRoot)
    }

    /**
     * 在给定的若干目录里查找现成的运行时组件。
     *
     * 典型搜索范围：`/sdcard/Download`、`/data/data/com.termux/files/usr/bin`、
     * 应用外部文件目录、用户自己挑的文件夹。
     *
     * 行为约定：
     * - 目录不存在、无权限（`listFiles()` 返回 null 或抛异常）一律静默跳过，绝不让调用方崩在扫描上；
     * - 只认 [RuntimeSetupManager.ALLOWED_NAMES] 里的文件名；
     * - 可执行文件必须通过 ELF 头校验，固件只要非空即可；
     * - 同名文件只保留体积最大的那个（更可能是完整的那份）；
     * - 结果按 [DiscoveredRuntimeFile.targetName] 排序，最多 [MAX_SCAN_RESULTS] 条。
     *
     * @param searchDirs 待扫描目录，允许重复、允许不存在、允许不可读。
     */
    fun scanDirectoriesForRuntime(searchDirs: List<File>): List<DiscoveredRuntimeFile> {
        val found = LinkedHashMap<String, DiscoveredRuntimeFile>()
        val visitedDirs = HashSet<String>()

        searchDirs.forEach { root ->
            val pending = ArrayDeque<Pair<File, Int>>()
            pending.addLast(root to 1)

            while (pending.isNotEmpty() && found.size < MAX_SCAN_RESULTS) {
                val (dir, depth) = pending.removeFirst()
                if (!visitedDirs.add(canonicalKey(dir, dir.absolutePath))) continue
                if (!isReadableDirectory(dir)) continue

                val children = listFilesOrEmpty(dir).sortedBy { it.name }

                children.forEach { child ->
                    if (found.size >= MAX_SCAN_RESULTS) return@forEach
                    val name = child.name
                    if (name !in RuntimeSetupManager.ALLOWED_NAMES) {
                        // 目录本身可能还藏着组件，深度未到上限就继续往下走。
                        if (depth < MAX_SCAN_DEPTH && isReadableDirectory(child)) {
                            pending.addLast(child to depth + 1)
                        }
                        return@forEach
                    }
                    val candidate = runCatching { buildCandidate(child) }.getOrNull() ?: return@forEach
                    val existing = found[candidate.targetName]
                    if (existing == null || candidate.sizeBytes > existing.sizeBytes) {
                        found[candidate.targetName] = candidate
                    }
                }
            }
        }

        return found.values.sortedBy { it.targetName }
    }

    // ------------------------------------------------------------- helpers

    /** 校验单个文件是否可用，通过则包装成 [DiscoveredRuntimeFile]。 */
    private fun buildCandidate(file: File): DiscoveredRuntimeFile? {
        val name = file.name
        if (name !in RuntimeSetupManager.ALLOWED_NAMES) return null
        if (!file.isFile || !file.canRead()) return null

        val size = file.length()
        if (size <= 0L) return null

        // 固件只要求非空；QEMU 程序必须真的是 ELF。
        if (name in RuntimeSetupManager.EXECUTABLE_NAMES && !elfVerifier.isValidElfBinary(file)) {
            return null
        }
        return DiscoveredRuntimeFile(file = file, targetName = name, sizeBytes = size)
    }

    private fun isReadableDirectory(dir: File): Boolean =
        runCatching { dir.isDirectory && dir.canRead() }.getOrDefault(false)

    /** 无权限或 IO 异常时直接返回空列表，交给上层跳过。 */
    private fun listFilesOrEmpty(dir: File): List<File> =
        runCatching { dir.listFiles()?.toList() }.getOrNull().orEmpty()

    private fun canonicalKey(file: File, fallback: String): String =
        runCatching { file.canonicalPath }.getOrDefault(fallback)
}
