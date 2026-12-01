package com.novavm.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

@Serializable
internal data class ImportedRomFile(
    val version: Int = 1,
    val roms: List<ImportedRom> = emptyList()
)

/**
 * Curated open-source guest images plus user-imported disk/kernel images.
 *
 * Like [VmRepository] this is Android-free: everything lives under a plain
 * directory, so the catalogue and import flow are unit-testable.
 */
class RomRepository(
    val rootDir: File,
    private val json: Json = VmRepository.defaultJson,
    private val clock: () -> Long = System::currentTimeMillis
) {

    val romsDir: File = File(rootDir, "roms")
    val imagesDir: File = File(romsDir, "images")
    val indexFile: File = File(romsDir, "roms.json")

    /** Last known-good snapshot of [indexFile], refreshed on every save. */
    val indexBackupFile: File = File(romsDir, "roms.json.bak")

    /** Static catalogue of freely redistributable images. */
    val catalog: List<RomCatalogItem> = builtInCatalog()

    companion object {
        const val FORMAT_QCOW2 = "qcow2"
        const val FORMAT_RAW = "raw"
        private const val COPY_BUFFER = 64 * 1024

        /** Four byte QCOW2 magic "QFI\xfb". */
        val QCOW2_MAGIC = byteArrayOf(0x51, 0x46, 0x49, 0xFB.toByte())

        fun builtInCatalog(): List<RomCatalogItem> = listOf(
            // ------------------------------------------------------------ 安卓
            RomCatalogItem(
                id = "android-x86-9",
                name = "Android-x86",
                version = "9.0-r2",
                architecture = VmArchitecture.X86_64,
                category = "安卓",
                description = "主线 Android-x86 桌面版，支持 VirtIO GPU 硬件加速，开箱即用。",
                downloadUrl = "https://sourceforge.net/projects/android-x86/files/Release%209.0/android-x86_64-9.0-r2.iso/download",
                sourceUrl = "https://www.android-x86.org/",
                license = "GPL-2.0 / Apache-2.0",
                approxSizeMb = 921,
                mirrorUrl = "https://mirrors.tuna.tsinghua.edu.cn/osdn/android-x86/Release%209.0/android-x86_64-9.0-r2.iso",
                fileName = "android-x86_64-9.0-r2.iso",
                tags = listOf("推荐", "桌面安卓", "VirtIO")
            ),
            RomCatalogItem(
                id = "android-x86-8",
                name = "Android-x86",
                version = "8.1-r6",
                architecture = VmArchitecture.X86_64,
                category = "安卓",
                description = "Android 8.1 桌面版，体积更小，对老硬件与低内存更宽容。",
                downloadUrl = "https://sourceforge.net/projects/android-x86/files/Release%208.1/android-x86_64-8.1-r6.iso/download",
                sourceUrl = "https://www.android-x86.org/",
                license = "GPL-2.0 / Apache-2.0",
                approxSizeMb = 810,
                mirrorUrl = "https://mirrors.tuna.tsinghua.edu.cn/osdn/android-x86/Release%208.1/android-x86_64-8.1-r6.iso",
                fileName = "android-x86_64-8.1-r6.iso",
                tags = listOf("轻量兼容")
            ),
            RomCatalogItem(
                id = "blissos-16",
                name = "BlissOS",
                version = "16.9.6 (Android 13)",
                architecture = VmArchitecture.X86_64,
                category = "安卓",
                description = "基于 Android 13 的 BlissOS，带桌面模式界面与完整 VirtIO 支持，内置 GMS。",
                downloadUrl = "https://sourceforge.net/projects/blissos-x86/files/Official/Bliss-v16.9.6-x86_64-OFFICIAL-gapps.iso/download",
                sourceUrl = "https://blissos.org/",
                license = "GPL-3.0 / Apache-2.0",
                approxSizeMb = 1600,
                mirrorUrl = "https://mirrors.tuna.tsinghua.edu.cn/osdn/blissos-x86/Official/Bliss-v16.9.6-x86_64-OFFICIAL-gapps.iso",
                fileName = "Bliss-v16.9.6-x86_64-OFFICIAL-gapps.iso",
                tags = listOf("Android 13", "含 GMS")
            ),
            RomCatalogItem(
                id = "blissos-14",
                name = "BlissOS",
                version = "14.10.2 (Android 11)",
                architecture = VmArchitecture.X86_64,
                category = "安卓",
                description = "Android 11 的 BlissOS 纯净开源版，无 GMS，适合自建应用环境。",
                downloadUrl = "https://sourceforge.net/projects/blissos-x86/files/Official/Bliss-v14.10.2-x86_64-OFFICIAL-foss.iso/download",
                sourceUrl = "https://blissos.org/",
                license = "GPL-3.0 / Apache-2.0",
                approxSizeMb = 1200,
                mirrorUrl = "https://mirrors.tuna.tsinghua.edu.cn/osdn/blissos-x86/Official/Bliss-v14.10.2-x86_64-OFFICIAL-foss.iso",
                fileName = "Bliss-v14.10.2-x86_64-OFFICIAL-foss.iso",
                tags = listOf("Android 11", "开源纯净")
            ),
            RomCatalogItem(
                id = "lineage-gsi-21",
                name = "LineageOS GSI",
                version = "21.0 (Android 14)",
                architecture = VmArchitecture.ARM64,
                category = "安卓",
                description = "LineageOS 21 通用系统镜像（GSI），可在 ARM64 virt 虚拟主板上启动。",
                downloadUrl = "https://sourceforge.net/projects/andyyan-gsi/files/lineage-21-td/lineage-21.0-arm64-bvS.img.xz/download",
                sourceUrl = "https://download.lineageos.org/gsi",
                license = "Apache-2.0",
                approxSizeMb = 980,
                mirrorUrl = "https://mirrors.tuna.tsinghua.edu.cn/osdn/andyyan-gsi/lineage-21-td/lineage-21.0-arm64-bvS.img.xz",
                fileName = "lineage-21.0-arm64-bvS.img.xz",
                tags = listOf("ARM64", "Android 14", "支持 Root")
            ),
            RomCatalogItem(
                id = "aosp-gsi-13",
                name = "AOSP GSI",
                version = "13 (TrebleDroid)",
                architecture = VmArchitecture.ARM64,
                category = "安卓",
                description = "TrebleDroid 维护的 AOSP 13 通用镜像，无任何第三方改动，体积小启动快。",
                downloadUrl = "https://github.com/TrebleDroid/treble_experimentations/releases/download/v313/system-td-arm64-ab-vndklite.img.xz",
                sourceUrl = "https://github.com/TrebleDroid/treble_experimentations",
                license = "Apache-2.0",
                approxSizeMb = 850,
                fileName = "system-td-arm64-ab-vndklite.img.xz",
                tags = listOf("ARM64", "纯净 AOSP")
            ),
            RomCatalogItem(
                id = "primeos-2",
                name = "PrimeOS",
                version = "2.1.0 (Android 11)",
                architecture = VmArchitecture.X86_64,
                category = "安卓",
                description = "面向键鼠游戏场景优化的桌面安卓，内置按键映射与多窗口。",
                downloadUrl = "https://sourceforge.net/projects/primeos-plus/files/primeos_mainline_2.1.0.iso/download",
                sourceUrl = "https://www.primeos.in/",
                license = "GPL-3.0 / Apache-2.0",
                approxSizeMb = 1400,
                mirrorUrl = "https://mirrors.tuna.tsinghua.edu.cn/osdn/primeos-plus/primeos_mainline_2.1.0.iso",
                fileName = "primeos_mainline_2.1.0.iso",
                tags = listOf("游戏优化", "键鼠映射")
            ),

            // -------------------------------------------------------- 轻量 Linux
            RomCatalogItem(
                id = "alpine-arm64",
                name = "Alpine Linux",
                version = "3.20.3 Standard",
                architecture = VmArchitecture.ARM64,
                category = "轻量 Linux",
                description = "60 MB 级的 musl Linux 发行版，几秒内启动完成，适合控制台虚拟机。",
                downloadUrl = "https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/releases/aarch64/alpine-standard-3.20.3-aarch64.iso",
                sourceUrl = "https://gitlab.alpinelinux.org/alpine/aports",
                license = "MIT",
                approxSizeMb = 64,
                mirrorUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-standard-3.20.3-aarch64.iso",
                fileName = "alpine-standard-3.20.3-aarch64.iso",
                tags = listOf("清华镜像", "极速启动", "推荐")
            ),
            RomCatalogItem(
                id = "alpine-x86_64",
                name = "Alpine Linux",
                version = "3.20.3 Virt",
                architecture = VmArchitecture.X86_64,
                category = "轻量 Linux",
                description = "Alpine 的 virt 版本，专为虚拟化裁剪，无多余固件与驱动。",
                downloadUrl = "https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/releases/x86_64/alpine-virt-3.20.3-x86_64.iso",
                sourceUrl = "https://gitlab.alpinelinux.org/alpine/aports",
                license = "MIT",
                approxSizeMb = 58,
                mirrorUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/x86_64/alpine-virt-3.20.3-x86_64.iso",
                fileName = "alpine-virt-3.20.3-x86_64.iso",
                tags = listOf("清华镜像", "极速启动")
            ),
            RomCatalogItem(
                id = "tinycore-x86_64",
                name = "Tiny Core Linux",
                version = "15.0 (CorePure64)",
                architecture = VmArchitecture.X86_64,
                category = "轻量 Linux",
                description = "仅 24 MB 的完整图形桌面系统，全部跑在内存里，秒级启动。",
                downloadUrl = "http://tinycorelinux.net/15.x/x86_64/release/CorePure64-15.0.iso",
                sourceUrl = "http://tinycorelinux.net/",
                license = "GPL-2.0",
                approxSizeMb = 24,
                mirrorUrl = "https://mirrors.tuna.tsinghua.edu.cn/tinycorelinux/15.x/x86_64/release/CorePure64-15.0.iso",
                fileName = "CorePure64-15.0.iso",
                tags = listOf("仅 24MB", "图形桌面")
            ),
            RomCatalogItem(
                id = "debian-arm64",
                name = "Debian GNU/Linux",
                version = "12 (bookworm) Cloud",
                architecture = VmArchitecture.ARM64,
                category = "轻量 Linux",
                description = "Debian 12 官方云镜像（QCOW2），预装内核与 cloud-init，开箱即用。",
                downloadUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-generic-arm64.qcow2",
                sourceUrl = "https://www.debian.org/",
                license = "DFSG / GPL",
                approxSizeMb = 340,
                mirrorUrl = "https://mirrors.tuna.tsinghua.edu.cn/debian-cdimage/cloud/bookworm/latest/debian-12-generic-arm64.qcow2",
                fileName = "debian-12-generic-arm64.qcow2",
                tags = listOf("QCOW2", "开箱即用")
            ),
            RomCatalogItem(
                id = "debian-x86_64",
                name = "Debian GNU/Linux",
                version = "12 (bookworm) Cloud",
                architecture = VmArchitecture.X86_64,
                category = "轻量 Linux",
                description = "Debian 12 官方云镜像（QCOW2），适用于 x86_64 VirtIO 虚拟主板。",
                downloadUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-generic-amd64.qcow2",
                sourceUrl = "https://www.debian.org/",
                license = "DFSG / GPL",
                approxSizeMb = 360,
                mirrorUrl = "https://mirrors.tuna.tsinghua.edu.cn/debian-cdimage/cloud/bookworm/latest/debian-12-generic-amd64.qcow2",
                fileName = "debian-12-generic-amd64.qcow2",
                tags = listOf("QCOW2", "开箱即用")
            ),
            RomCatalogItem(
                id = "ubuntu-arm64",
                name = "Ubuntu Server",
                version = "24.04 LTS (Noble)",
                architecture = VmArchitecture.ARM64,
                category = "轻量 Linux",
                description = "Ubuntu 24.04 LTS 云镜像，官方长期支持五年，预置内核与 cloud-init。",
                downloadUrl = "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cloud-images/noble/current/noble-server-cloudimg-arm64.img",
                sourceUrl = "https://cloud-images.ubuntu.com/noble/current/",
                license = "GPL-3.0 / Ubuntu 组件许可",
                approxSizeMb = 620,
                mirrorUrl = "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-arm64.img",
                fileName = "noble-server-cloudimg-arm64.img",
                tags = listOf("清华镜像", "LTS 长期支持")
            ),

            // ------------------------------------------------------ 开发与安全
            RomCatalogItem(
                id = "kali-arm64",
                name = "Kali Linux",
                version = "2024.3 NetInst",
                architecture = VmArchitecture.ARM64,
                category = "开发与安全",
                description = "Kali 网络安装镜像，按需挑选渗透测试工具，体量比完整版小得多。",
                downloadUrl = "https://mirrors.tuna.tsinghua.edu.cn/kali-images/current/kali-linux-2024.3-installer-netinst-arm64.iso",
                sourceUrl = "https://www.kali.org/get-kali/",
                license = "GPL-3.0 / 各工具原始许可",
                approxSizeMb = 480,
                mirrorUrl = "https://cdimage.kali.org/current/kali-linux-2024.3-installer-netinst-arm64.iso",
                fileName = "kali-linux-2024.3-installer-netinst-arm64.iso",
                tags = listOf("安全测试", "ARM64")
            ),
            RomCatalogItem(
                id = "arch-arm64",
                name = "Arch Linux ARM",
                version = "aarch64 latest",
                architecture = VmArchitecture.ARM64,
                category = "开发与安全",
                description = "Arch Linux ARM 官方 rootfs 压缩包，滚动更新，适合极客自建环境。",
                downloadUrl = "https://mirrors.tuna.tsinghua.edu.cn/archlinuxarm/os/ArchLinuxARM-aarch64-latest.tar.gz",
                sourceUrl = "https://archlinuxarm.org/",
                license = "GPL-2.0 及各方许可",
                approxSizeMb = 450,
                mirrorUrl = "http://mirror.archlinuxarm.org/aarch64/ArchLinuxARM-aarch64-latest.tar.gz",
                fileName = "ArchLinuxARM-aarch64-latest.tar.gz",
                tags = listOf("清华镜像", "极客滚动")
            ),
            RomCatalogItem(
                id = "freedos-x86",
                name = "FreeDOS",
                version = "1.3 LiveCD",
                architecture = VmArchitecture.X86_64,
                category = "开发与安全",
                description = "35 MB 的经典 DOS 环境，不依赖 KVM 加速也能流畅运行老软件。",
                downloadUrl = "https://www.ibiblio.org/pub/micro/pc-stuff/freedos/files/distributions/1.3/official/FD13LIVE.iso",
                sourceUrl = "https://www.freedos.org/",
                license = "GPL-2.0",
                approxSizeMb = 35,
                mirrorUrl = "https://www.ibiblio.org/pub/micro/pc-stuff/freedos/files/distributions/1.3/official/FD13-LiveCD.zip",
                fileName = "FD13LIVE.iso",
                tags = listOf("怀旧经典", "免 KVM")
            )
        )

        /** 目录中已声明 [RomCatalogItem.fileName] 的文件名列表，供“是否已下载”判断复用。 */
        fun catalogFileNames(items: List<RomCatalogItem> = builtInCatalog()): List<String> =
            items.map { it.fileName }.filter { it.isNotBlank() }
    }

    // ---------------------------------------------------------------- index

    private fun ensureDirs() {
        listOf(romsDir, imagesDir).forEach { dir ->
            if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) {
                throw IOException("Unable to create ${dir.absolutePath}")
            }
        }
    }

    @Synchronized
    fun loadAll(): List<ImportedRom> {
        if (!indexFile.exists()) return emptyList()
        val raw = JsonPersistence.readOrNull(indexFile) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        parseRoms(raw)?.let { return it }

        // The index exists and is non-empty, yet does not parse. Recover the last
        // good catalogue instead of pretending the user imported nothing, and
        // keep the unreadable bytes aside so a later save cannot destroy them.
        val recovered = JsonPersistence.readOrNull(indexBackupFile)?.let(::parseRoms)
        JsonPersistence.preserveCorrupt(indexFile, clock())
        if (recovered != null) {
            // Repair the index so the next save starts from good state again.
            runCatching {
                JsonPersistence.writeAtomically(indexFile, encodeRoms(recovered))
            }
            return recovered
        }
        return emptyList()
    }

    @Synchronized
    fun saveAll(roms: List<ImportedRom>) {
        ensureDirs()
        // Only a parseable index is worth keeping as the fallback snapshot; a
        // corrupt one must not overwrite the last good backup.
        JsonPersistence.backupIfValid(indexFile, indexBackupFile) { parseRoms(it) != null }
        JsonPersistence.writeAtomically(indexFile, encodeRoms(roms))
    }

    private fun encodeRoms(roms: List<ImportedRom>): String =
        json.encodeToString(ImportedRomFile(roms = roms))

    /** Parses an import index, or null when [raw] cannot be decoded. */
    private fun parseRoms(raw: String): List<ImportedRom>? {
        if (raw.isBlank()) return null
        runCatching { json.decodeFromString<ImportedRomFile>(raw).roms }
            .getOrNull()
            ?.let { return it }
        // Tolerate a bare JSON array written by older builds.
        runCatching { json.decodeFromString<List<ImportedRom>>(raw) }
            .getOrNull()
            ?.let { return it }
        return null
    }

    fun imported(): List<ImportedRom> = loadAll()

    fun find(id: String): ImportedRom? = loadAll().firstOrNull { it.id == id }

    fun catalogItem(id: String): RomCatalogItem? = catalog.firstOrNull { it.id == id }

    // --------------------------------------------------------------- import

    /**
     * Copies [input] into `roms/images/<name>` and registers it. The file
     * extension is preserved, and collisions get a `-1`, `-2`, ... suffix.
     */
    @Synchronized
    fun importRom(
        input: InputStream,
        fileName: String,
        displayName: String = fileName,
        architecture: VmArchitecture = VmArchitecture.ARM64,
        performDetect: Boolean = true
    ): ImportedRom {
        ensureDirs()
        val safeName = sanitizeFileName(fileName)
        require(safeName.isNotBlank()) { "fileName must not be blank" }
        val target = uniqueTarget(safeName)

        input.use { stream ->
            target.outputStream().use { output -> stream.copyTo(output, COPY_BUFFER) }
        }

        val detected = if (performDetect) detectFormat(target) else FORMAT_RAW
        val rom = ImportedRom(
            id = UUID.randomUUID().toString(),
            displayName = displayName.ifBlank { safeName },
            fileName = target.name,
            absolutePath = target.absolutePath,
            format = detected,
            sizeBytes = target.length(),
            architecture = architecture,
            importedAtEpochMs = clock()
        )
        saveAll(loadAll() + rom)
        return rom
    }

    /** Registers an image that the user already placed in `roms/images`. */
    @Synchronized
    fun registerExistingImage(
        file: File,
        displayName: String = file.name,
        architecture: VmArchitecture = VmArchitecture.ARM64
    ): ImportedRom {
        require(file.isFile) { "Not a file: ${file.absolutePath}" }
        ensureDirs()
        val target = if (file.parentFile == imagesDir) file else {
            file.copyTo(uniqueTarget(file.name), overwrite = false)
        }
        val rom = ImportedRom(
            id = UUID.randomUUID().toString(),
            displayName = displayName,
            fileName = target.name,
            absolutePath = target.absolutePath,
            format = detectFormat(target),
            sizeBytes = target.length(),
            architecture = architecture,
            importedAtEpochMs = clock()
        )
        saveAll(loadAll() + rom)
        return rom
    }

    @Synchronized
    fun delete(id: String, deleteFile: Boolean = true): Boolean {
        val existing = loadAll()
        val rom = existing.firstOrNull { it.id == id } ?: return false
        saveAll(existing.filterNot { it.id == id })
        if (deleteFile) {
            val file = File(rom.absolutePath)
            if (file.isFile && file.parentFile?.canonicalFile == imagesDir.canonicalFile) {
                file.delete()
            }
        }
        return true
    }

    // --------------------------------------------------------------- helpers

    /**
     * Reads the first four bytes: QCOW2 magic means "qcow2", anything else is
     * treated as a flat raw image.
     */
    fun detectFormat(file: File): String {
        if (!file.isFile || file.length() < 4) return FORMAT_RAW
        return try {
            file.inputStream().use { stream ->
                val header = ByteArray(4)
                val read = stream.read(header)
                if (read == 4 && header.contentEquals(QCOW2_MAGIC)) FORMAT_QCOW2 else FORMAT_RAW
            }
        } catch (io: IOException) {
            FORMAT_RAW
        }
    }

    fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.map { ch ->
            when {
                ch.isLetterOrDigit() -> ch
                ch in "-_. " -> ch
                else -> '_'
            }
        }.joinToString("").trim()
        return cleaned.take(120)
    }

    private fun uniqueTarget(fileName: String): File {
        var candidate = File(imagesDir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(imagesDir, "$stem-$counter$ext")
            counter++
        }
        return candidate
    }
}
