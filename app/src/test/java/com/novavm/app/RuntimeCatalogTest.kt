package com.novavm.app

import com.novavm.app.engine.DiscoveredRuntimeFile
import com.novavm.app.engine.RuntimeAssetKind
import com.novavm.app.engine.RuntimeCatalog
import com.novavm.app.engine.RuntimeSetupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 运行时目录（[RuntimeCatalog]）与本地扫描器 [RuntimeCatalog.scanDirectoriesForRuntime] 的纯 JVM 测试。
 *
 * 全程不触网，只做数据一致性校验，以及在 [TemporaryFolder] 临时目录上验证扫描行为。
 */
class RuntimeCatalogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ---------------------------------------------------------------- 样本

    /** 合法 ELF 头：0x7F 'E' 'L' 'F' + 填充。 */
    private val elfBytes: ByteArray
        get() = byteArrayOf(
            0x7F,
            'E'.code.toByte(),
            'L'.code.toByte(),
            'F'.code.toByte()
        ) + ByteArray(60) { index -> index.toByte() }

    /** 明显不是 ELF 的内容（PE 的 MZ 头）。 */
    private val garbageBytes: ByteArray
        get() = byteArrayOf(0x4D, 0x5A, 0x00, 0x00) + ByteArray(32)

    /** 固件内容：不要求 ELF，非空即可。 */
    private val firmwareBytes: ByteArray
        get() = ByteArray(128) { 0x5A.toByte() }

    // ------------------------------------------------------- items 数据校验

    @Test
    fun `items is not empty and every id is non blank and unique`() {
        assertTrue("运行时目录不应为空", RuntimeCatalog.items.isNotEmpty())

        val ids = RuntimeCatalog.items.map { it.id }
        ids.forEach { id ->
            assertTrue("id 不能为空或空白：'$id'", id.isNotBlank())
            // id 会用作下载临时文件名与状态 key，必须宽松安全。
            assertTrue("id 只允许小写字母、数字和连字符：'$id'", id.matches(LOWERCASE_ID))
        }
        assertEquals("存在重复的 id：$ids", ids.size.toLong(), ids.toSet().size.toLong())
    }

    @Test
    fun `every item has a usable name version and chinese description`() {
        RuntimeCatalog.items.forEach { item ->
            assertTrue("${item.id} 的 name 不能为空", item.name.isNotBlank())
            assertTrue("${item.id} 的 version 不能为空", item.version.isNotBlank())
            assertTrue("${item.id} 的说明必须是非空中文文案", item.description.containsCjk())
            assertTrue("${item.id} 的 name 应为中文文案", item.name.containsCjk())
            assertTrue("${item.id} 的近似体积必须为正数", item.approxSizeMb > 0)
            assertEquals(
                "${item.id} 的体积文案应与 approxSizeMb 一致",
                "${item.approxSizeMb} MB",
                item.approxSizeLabel
            )
        }
    }

    @Test
    fun `target file names are whitelisted unless the item is an archive`() {
        RuntimeCatalog.items.forEach { item ->
            assertFalse("${item.id} 的 targetFileName 不能为空", item.targetFileName.isBlank())
            assertEquals(
                "${item.id} 的 targetFileName 只应该是文件名，不能带路径分隔符",
                item.targetFileName,
                item.targetFileName.substringAfterLast('/').substringAfterLast('\\')
            )

            if (item.isArchive) {
                assertTrue(
                    "${item.id} 是压缩包，包名应带容器后缀（.zip / .deb）：${item.targetFileName}",
                    item.targetFileName.endsWith(".zip") || item.targetFileName.endsWith(".deb")
                )
                assertTrue("${item.id} 标记为 isBundle", item.isBundle)
            } else {
                assertTrue(
                    "${item.id} 的单文件组件必须命中 RuntimeSetupManager.ALLOWED_NAMES：" +
                        item.targetFileName,
                    item.targetFileName in RuntimeSetupManager.ALLOWED_NAMES
                )
                assertFalse("${item.id} 未标记为压缩包", item.isBundle)
            }
        }
    }

    @Test
    fun `download urls and mirrors are well formed https links`() {
        RuntimeCatalog.items.forEach { item ->
            assertValidHttpsUrl(item.id, "downloadUrl", item.downloadUrl)

            if (item.mirrorUrl.isNotBlank()) {
                assertValidHttpsUrl(item.id, "mirrorUrl", item.mirrorUrl)
                assertTrue("${item.id} 有镜像时 hasMirror 应为 true", item.hasMirror)
            } else {
                assertFalse("${item.id} 没有镜像时 hasMirror 应为 false", item.hasMirror)
            }
        }
    }

    @Test
    fun `catalog exposes the curated firmware and arm64 runtime entries`() {
        val firmware = RuntimeCatalog.itemById("uefi-edk2-aarch64")
        assertNotNull("缺少 UEFI 固件条目", firmware)
        requireNotNull(firmware)
        assertEquals(RuntimeAssetKind.UEFI_FIRMWARE, firmware.kind)
        assertEquals(RuntimeSetupManager.UEFI_AARCH64, firmware.targetFileName)
        assertTrue("主链接应是可直接导入的 .fd", firmware.downloadUrl.endsWith(".fd"))
        assertTrue("固件应给出 bz2 备用镜像", firmware.mirrorUrl.endsWith(".bz2"))

        val runtime = RuntimeCatalog.itemById("termux-qemu-aarch64")
        assertNotNull("缺少 ARM64 运行时包条目", runtime)
        requireNotNull(runtime)
        assertEquals(RuntimeAssetKind.RUNTIME_BUNDLE, runtime.kind)
        assertTrue("运行时包需要解包", runtime.isArchive)
        assertTrue("主链接应是可解包的 .deb", runtime.downloadUrl.endsWith(".deb"))
        listOf("qemu-system-aarch64", "qemu-system-x86_64", "qemu-img").forEach { binary ->
            assertTrue("说明里应提到 $binary", runtime.description.contains(binary))
        }

        val x86 = RuntimeCatalog.itemById("termux-qemu-x86-64")
        assertNotNull("缺少 x86_64 运行时包条目", x86)
        requireNotNull(x86)
        assertEquals(RuntimeAssetKind.RUNTIME_BUNDLE, x86.kind)
        assertTrue("x86_64 包同样需要解包", x86.isArchive)
        assertTrue("主链接应是可解包的 .deb", x86.downloadUrl.endsWith(".deb"))
        assertTrue("说明里应提到 qemu-system-x86_64", x86.description.contains("qemu-system-x86_64"))

        // 旧的死链条目（404 的 vectras zip、过期的 8.2.0 deb）必须已经从目录里移除。
        assertNull(RuntimeCatalog.itemById("vectras-qemu-arm64"))
        assertNull(RuntimeCatalog.itemById("termux-qemu-guide"))

        // 未知 id 返回 null，不抛异常。
        assertNull(RuntimeCatalog.itemById("no-such-runtime"))
        assertNull(RuntimeCatalog.itemById(""))
    }

    @Test
    fun `catalog never points at the retired dead links`() {
        val urls = RuntimeCatalog.items.flatMap { listOf(it.downloadUrl, it.mirrorUrl) }
        urls.filter { it.isNotBlank() }.forEach { url ->
            assertFalse("仍在引用已失效的 Vectras zip：$url", url.contains("vectras-qemu-arm64.zip"))
            assertFalse("仍在引用已下架的 8.2.0 deb：$url", url.contains("8.2.0"))
        }
    }

    @Test
    fun `downloadItems mirrors items and the size total matches`() {
        assertEquals(RuntimeCatalog.items, RuntimeCatalog.downloadItems)
        assertEquals(
            RuntimeCatalog.items.sumOf { it.approxSizeMb }.toLong(),
            RuntimeCatalog.totalApproxSizeMb.toLong()
        )
    }

    @Test
    fun `kindLabel returns chinese labels for every kind`() {
        RuntimeAssetKind.values().forEach { kind ->
            val label = RuntimeCatalog.kindLabel(kind)
            assertTrue("$kind 的中文文案不能为空", label.isNotBlank())
            assertTrue("$kind 的文案应为中文：$label", label.containsCjk())
        }
    }

    @Test
    fun `termux install guide lists the exact package commands`() {
        val guide = RuntimeCatalog.termuxInstallGuide

        assertTrue(guide.isNotBlank())
        assertTrue(
            "指南必须包含准确的 pkg install 命令",
            guide.contains(
                "pkg install qemu-system-aarch64-headless qemu-system-x86-64-headless qemu-utils"
            )
        )
        assertTrue(guide.contains("qemu-system-aarch64"))
        assertTrue(guide.contains("qemu-system-x86_64"))
        assertTrue(guide.contains("qemu-img"))
        assertTrue("应说明无需 root", guide.contains("root"))
    }

    // ------------------------------------------------------ 本地目录扫描

    @Test
    fun `scanDirectoriesForRuntime finds elf binaries and firmware in a plain directory`() {
        val download = tempFolder.newFolder("Download")
        File(download, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)
        File(download, RuntimeSetupManager.UEFI_AARCH64).writeBytes(firmwareBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(download))

        assertEquals(2L, found.size.toLong())
        assertEquals(
            listOf(RuntimeSetupManager.QEMU_AARCH64, RuntimeSetupManager.UEFI_AARCH64).sorted(),
            found.map { it.targetName }
        )

        val qemu = found.first { it.targetName == RuntimeSetupManager.QEMU_AARCH64 }
        assertTrue("qemu 应被识别为可执行文件", qemu.isExecutable)
        assertEquals(elfBytes.size.toLong(), qemu.sizeBytes)
        assertEquals(File(download, RuntimeSetupManager.QEMU_AARCH64), qemu.file)
        assertTrue("qemu 文件应为合法 ELF", RuntimeSetupManager(download).isValidElfBinary(qemu.file))

        val firmware = found.first { it.targetName == RuntimeSetupManager.UEFI_AARCH64 }
        assertFalse("固件不应被当成可执行文件", firmware.isExecutable)
        assertEquals(firmwareBytes.size.toLong(), firmware.sizeBytes)
    }

    @Test
    fun `scanDirectoriesForRuntime ignores non elf garbage empty files and unrelated names`() {
        val dir = tempFolder.newFolder("mixed")
        // 文件名命中白名单，但根本不是 ELF —— 必须被丢掉。
        File(dir, RuntimeSetupManager.QEMU_X86_64).writeBytes(garbageBytes)
        // 文件名命中白名单，但是空壳 —— 必须被丢掉。
        File(dir, RuntimeSetupManager.QEMU_IMG).writeBytes(ByteArray(0))
        // 合法的固件（只要求非空），应当保留。
        File(dir, RuntimeSetupManager.UEFI_AARCH64).writeBytes(firmwareBytes)
        // 白名单之外的文件一律忽略。
        File(dir, "README.txt").writeText("无关文件")
        File(dir, "qemu-system-aarch64.exe").writeBytes(elfBytes)
        File(dir, "qemu-system-riscv64").writeBytes(elfBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(dir))

        assertEquals(1L, found.size.toLong())
        assertEquals(RuntimeSetupManager.UEFI_AARCH64, found.first().targetName)
    }

    @Test
    fun `scanDirectoriesForRuntime tolerates missing and duplicate directories`() {
        val missing = File(tempFolder.root, "definitely-not-here")
        assertFalse(missing.exists())

        // 不存在、重复、甚至把普通文件当目录传进来，都不应该抛异常。
        val present = tempFolder.newFolder("present")
        File(present, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)
        val notADirectory = tempFolder.newFile("not-a-dir.txt")

        val found = RuntimeCatalog.scanDirectoriesForRuntime(
            listOf(missing, present, present, notADirectory)
        )

        assertEquals(1L, found.size.toLong())
        assertEquals(RuntimeSetupManager.QEMU_AARCH64, found.first().targetName)
        assertTrue(RuntimeCatalog.scanDirectoriesForRuntime(emptyList()).isEmpty())
    }

    @Test
    fun `scanDirectoriesForRuntime looks a couple of levels down without walking forever`() {
        val root = tempFolder.newFolder("root")
        val nested = File(root, "qemu/bin").apply { mkdirs() }
        File(nested, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(root))

        assertTrue(
            "深度 ${RuntimeCatalog.MAX_SCAN_DEPTH} 内的子目录应被扫描到",
            found.any { it.targetName == RuntimeSetupManager.QEMU_AARCH64 }
        )
    }

    @Test
    fun `scanDirectoriesForRuntime keeps the largest duplicate and sorts by target name`() {
        val a = tempFolder.newFolder("a")
        val b = tempFolder.newFolder("b")
        File(a, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)
        File(b, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes + ByteArray(512))
        File(a, RuntimeSetupManager.UEFI_AARCH64).writeBytes(firmwareBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(a, b))

        assertEquals(2L, found.size.toLong())
        assertEquals(
            "结果应按 targetName 排序",
            found.map { it.targetName }.sorted(),
            found.map { it.targetName }
        )
        val qemu = found.first { it.targetName == RuntimeSetupManager.QEMU_AARCH64 }
        assertEquals("同名的两份应保留更大的那份", (elfBytes.size + 512).toLong(), qemu.sizeBytes)
        assertEquals(File(b, RuntimeSetupManager.QEMU_AARCH64), qemu.file)
    }

    @Test
    fun `scan limits are sane and honoured`() {
        // 上限本身要是合理的小数字，否则界面会被上千条结果拖垮。
        assertTrue(RuntimeCatalog.MAX_SCAN_RESULTS in 1..256)
        assertTrue(RuntimeCatalog.MAX_SCAN_DEPTH >= 1)

        val dir = tempFolder.newFolder("capped")
        File(dir, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)
        File(dir, RuntimeSetupManager.UEFI_AARCH64).writeBytes(firmwareBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(dir))
        assertTrue(found.size <= RuntimeCatalog.MAX_SCAN_RESULTS)
    }

    @Test
    fun `DiscoveredRuntimeFile reports size labels and executable flag`() {
        val elfFile = File(tempFolder.newFolder("meta"), RuntimeSetupManager.QEMU_IMG)
            .apply { writeBytes(elfBytes) }

        val executable = DiscoveredRuntimeFile(elfFile, RuntimeSetupManager.QEMU_IMG, 512L)
        assertTrue(executable.isExecutable)
        assertEquals("512 B", executable.sizeLabel)

        val megabyte =
            DiscoveredRuntimeFile(elfFile, RuntimeSetupManager.UEFI_AARCH64, 2L * 1024L * 1024L)
        assertFalse(megabyte.isExecutable)
        assertEquals("2 MB", megabyte.sizeLabel)
    }

    // ------------------------------------------------------------- helpers

    private fun assertValidHttpsUrl(itemId: String, field: String, url: String) {
        assertTrue("$itemId 的 $field 不能为空", url.isNotBlank())
        assertTrue("$itemId 的 $field 必须是 https 直链：$url", url.startsWith("https://"))
        assertFalse("$itemId 的 $field 不能含空格：$url", url.any { it.isWhitespace() })
        assertTrue("$itemId 的 $field 太短，不是完整链接：$url", url.length > "https://".length + 3)
        assertTrue(
            "$itemId 的 $field 应包含主机名：$url",
            url.substringAfter("https://").contains('.')
        )
        assertFalse("$itemId 的 $field 不应是目录路径：$url", url.endsWith("/"))
    }

    /** 是否包含至少一个汉字，用来确认用户可见文案是简体中文。 */
    private fun String.containsCjk(): Boolean = any { char -> char.code in 0x4E00..0x9FFF }

    private companion object {
        /** 小写字母、数字、连字符组成的 id。 */
        val LOWERCASE_ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    }
}
