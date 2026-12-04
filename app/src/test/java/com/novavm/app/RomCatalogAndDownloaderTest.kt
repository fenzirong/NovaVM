package com.novavm.app

import com.novavm.app.data.RomCatalogItem
import com.novavm.app.data.RomDownloader
import com.novavm.app.data.RomRepository
import com.novavm.app.data.VmArchitecture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 内置镜像目录 + 下载器纯函数的 JVM 测试（不触网）。
 *
 * 目录断言的重点是“每一项都能真的下到二进制文件”：不允许目录页 URL、不允许
 * 空文件名、不允许重复 id；下载器断言的重点是 HTML 响应能被干净地拦下来。
 */
class RomCatalogAndDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val catalog: List<RomCatalogItem> = RomRepository.builtInCatalog()

    // ------------------------------------------------------------ 目录覆盖面

    @Test
    fun `catalog ships at least fifteen entries`() {
        assertTrue("目录条目太少：${catalog.size}", catalog.size >= 15)
    }

    @Test
    fun `catalog covers the three chinese categories with both architectures`() {
        val categories = catalog.map { it.category }.toSet()
        assertTrue("缺少「安卓」分类", categories.contains("安卓"))
        assertTrue("缺少「轻量 Linux」分类", categories.contains("轻量 Linux"))
        assertTrue("缺少「开发与安全」分类", categories.contains("开发与安全"))

        val architectures = catalog.map { it.architecture }.toSet()
        assertTrue("缺少 ARM64 条目", architectures.contains(VmArchitecture.ARM64))
        assertTrue("缺少 X86_64 条目", architectures.contains(VmArchitecture.X86_64))
    }

    @Test
    fun `catalog gives every category at least two entries`() {
        val byCategory = catalog.groupBy { it.category }
        listOf("安卓", "轻量 Linux", "开发与安全").forEach { category ->
            val size = byCategory[category]?.size ?: 0
            assertTrue("分类「$category」条目过少：$size", size >= 2)
        }
    }

    @Test
    fun `catalog ids are unique`() {
        val ids = catalog.map { it.id }
        assertEquals("id 有重复", ids.size, ids.toSet().size)
    }

    @Test
    fun `catalog entries all declare a usable file name`() {
        catalog.forEach { item ->
            assertTrue("${item.id} 缺 fileName", item.fileName.isNotBlank())
            assertFalse("${item.id} 的 fileName 是目录", item.fileName.endsWith("/"))
            assertTrue("${item.id} 的 fileName 没有扩展名：${item.fileName}", item.fileName.contains('.'))
            assertFalse("${item.id} 的 fileName 含路径分隔符", item.fileName.contains('/'))
        }
    }

    // -------------------------------------------------------- 下载地址有效性

    @Test
    fun `every download url points at a file not an html directory page`() {
        catalog.forEach { item ->
            val url = item.downloadUrl
            assertTrue(
                "${item.id} 不是绝对地址：$url",
                url.startsWith("http://") || url.startsWith("https://")
            )
            assertFalse("${item.id} 指向了目录（以 / 结尾）：$url", url.endsWith("/"))

            val lastSegment = url.substringAfterLast('/')
            val looksLikeFile =
                lastSegment.contains('.') || lastSegment.equals("download", ignoreCase = true)
            assertTrue("${item.id} 的末段不像文件：$url", looksLikeFile)
        }
    }

    @Test
    fun `mirror urls are optional but never directory pages`() {
        catalog.forEach { item ->
            val mirror = item.mirrorUrl
            if (mirror.isBlank()) return@forEach
            assertTrue(
                "${item.id} 的镜像地址不是绝对地址：$mirror",
                mirror.startsWith("http://") || mirror.startsWith("https://")
            )
            assertFalse("${item.id} 的镜像地址以 / 结尾：$mirror", mirror.endsWith("/"))
            assertTrue("${item.id} 的镜像地址与主地址相同", mirror != item.downloadUrl)
        }
    }

    @Test
    fun `catalog no longer leans on tuna and prefers live mirrors`() {
        catalog.forEach { item ->
            val urls = listOf(item.downloadUrl, item.mirrorUrl) + item.extraMirrors
            urls.filter { it.isNotBlank() }.forEach { url ->
                // 清华 TUNA 对不少出口 IP 直接 403，已整体替换为官方 CDN / 阿里云 / 中科大。
                assertFalse(
                    "${item.id} 仍在使用会 403 的清华镜像：$url",
                    url.contains("tuna.tsinghua.edu.cn")
                )
            }
        }

        // 主链路挂掉时还得能下：带备用镜像的条目不能太少。
        val withMirror = catalog.count { it.mirrorUrl.isNotBlank() || it.extraMirrors.isNotEmpty() }
        assertTrue(
            "带备用镜像的条目太少：$withMirror/${catalog.size}",
            withMirror >= 5
        )
    }

    @Test
    fun `catalog extra mirrors are absolute non directory urls`() {
        catalog.forEach { item ->
            item.extraMirrors.forEach { url ->
                assertTrue(
                    "${item.id} 的备用镜像不是绝对地址：$url",
                    url.startsWith("http://") || url.startsWith("https://")
                )
                assertFalse("${item.id} 的备用镜像以 / 结尾：$url", url.endsWith("/"))
                assertTrue("${item.id} 的备用镜像与主地址重复：$url", url != item.downloadUrl)
                assertTrue("${item.id} 的备用镜像与 mirrorUrl 重复：$url", url != item.mirrorUrl)
            }
        }
    }

    @Test
    fun `catalog metadata stays display friendly`() {
        catalog.forEach { item ->
            assertTrue("${item.id} 缺名称", item.name.isNotBlank())
            assertTrue("${item.id} 缺版本", item.version.isNotBlank())
            assertTrue("${item.id} 缺描述", item.description.isNotBlank())
            assertTrue("${item.id} 缺来源地址", item.sourceUrl.isNotBlank())
            assertTrue("${item.id} 缺许可证", item.license.isNotBlank())
            assertTrue("${item.id} 体积不合理", item.approxSizeMb in 1L..10_000L)
        }
    }

    // ------------------------------------------------ 新字段的向后兼容默认值

    @Test
    fun `new catalog fields fall back to backward compatible defaults`() {
        val legacy = RomCatalogItem(
            id = "legacy",
            name = "Legacy",
            version = "1",
            architecture = VmArchitecture.ARM64,
            category = "安卓",
            description = "旧构造方式",
            downloadUrl = "https://example.invalid/legacy.iso",
            sourceUrl = "https://example.invalid/",
            license = "MIT",
            approxSizeMb = 10
        )

        assertEquals("", legacy.mirrorUrl)
        assertEquals("", legacy.fileName)
        assertTrue(legacy.tags.isEmpty())
    }

    // ------------------------------------------------------ HTML 响应拦截

    @Test
    fun `isHtmlContentType rejects html pages`() {
        assertTrue(RomDownloader.isHtmlContentType("text/html"))
        assertTrue(RomDownloader.isHtmlContentType("text/html; charset=utf-8"))
        assertTrue(RomDownloader.isHtmlContentType("TEXT/HTML;charset=UTF-8"))
        assertTrue(RomDownloader.isHtmlContentType("  text/html  "))
        assertTrue(RomDownloader.isHtmlContentType("application/xhtml+xml"))
    }

    @Test
    fun `isHtmlContentType accepts real binary content types`() {
        assertFalse(RomDownloader.isHtmlContentType(null))
        assertFalse(RomDownloader.isHtmlContentType(""))
        assertFalse(RomDownloader.isHtmlContentType("   "))
        assertFalse(RomDownloader.isHtmlContentType("application/octet-stream"))
        assertFalse(RomDownloader.isHtmlContentType("application/x-iso9660-image"))
        assertFalse(RomDownloader.isHtmlContentType("application/x-xz"))
        assertFalse(RomDownloader.isHtmlContentType("application/gzip"))
        assertFalse(RomDownloader.isHtmlContentType("image/png"))
        // 近邻类型不应被误伤：纯文本 / XML 都不是 HTML 页面。
        assertFalse(RomDownloader.isHtmlContentType("text/plain"))
        assertFalse(RomDownloader.isHtmlContentType("text/xml"))
    }

    @Test
    fun `html error message is the documented chinese text`() {
        assertEquals("链接返回了 HTML 页面而非二进制镜像", RomDownloader.HTML_CONTENT_ERROR)
    }

    // ---------------------------------------------------------- 重定向解析

    @Test
    fun `redirect status set covers the manual follow list`() {
        listOf(301, 302, 303, 307, 308).forEach { code ->
            assertTrue("$code 应被当作重定向", RomDownloader.isRedirectStatus(code))
        }
        listOf(200, 206, 204, 304, 400, 403, 404, 500).forEach { code ->
            assertFalse("$code 不应被当作重定向", RomDownloader.isRedirectStatus(code))
        }
        assertEquals(6, RomDownloader.MAX_REDIRECTS)
    }

    @Test
    fun `resolveRedirect handles absolute cross protocol and relative locations`() {
        val base = "https://sourceforge.net/projects/android-x86/files/Release%209.0/" +
            "android-x86_64-9.0-r2.iso/download"

        assertEquals(
            "https://mirrors.tuna.tsinghua.edu.cn/osdn/android-x86/Release%209.0/android-x86_64-9.0-r2.iso",
            RomDownloader.resolveRedirect(
                base,
                "https://mirrors.tuna.tsinghua.edu.cn/osdn/android-x86/Release%209.0/android-x86_64-9.0-r2.iso"
            )
        )
        assertEquals(
            "http://tinycorelinux.net/15.x/x86_64/release/CorePure64-15.0.iso",
            RomDownloader.resolveRedirect(
                base,
                "http://tinycorelinux.net/15.x/x86_64/release/CorePure64-15.0.iso"
            )
        )
        assertEquals(
            "https://downloads.sourceforge.net/project/android-x86/Release%209.0/" +
                "android-x86_64-9.0-r2.iso",
            RomDownloader.resolveRedirect(
                base,
                "//downloads.sourceforge.net/project/android-x86/Release%209.0/" +
                    "android-x86_64-9.0-r2.iso"
            )
        )
        assertEquals(
            // RFC 3986：相对地址替换掉 base 的最后一段（"download"），保留其父目录。
            "https://sourceforge.net/projects/android-x86/files/Release%209.0/" +
                "android-x86_64-9.0-r2.iso/next.iso",
            RomDownloader.resolveRedirect(base, "next.iso")
        )
        assertEquals(
            "https://example.invalid/images/cloud/bookworm/latest/debian-12-generic-arm64.qcow2",
            RomDownloader.resolveRedirect(
                "https://example.invalid/images/cloud/bookworm/latest/",
                "/images/cloud/bookworm/latest/debian-12-generic-arm64.qcow2"
            )
        )
    }

    @Test
    fun `resolveRedirect keeps the base url for blank locations`() {
        val base = "https://example.invalid/a/b.iso"
        assertEquals(base, RomDownloader.resolveRedirect(base, "   "))
    }

    // ------------------------------------------------------ 运行时包下载目录

    @Test
    fun `runtime downloader keeps downloads under the configured directory`() {
        val root = tempFolder.newFolder("novavm-runtime")
        val downloader = RomDownloader(runtimeDir = root)

        assertEquals(
            File(root, RomDownloader.DOWNLOAD_DIR_NAME).absolutePath,
            downloader.runtimeDownloadsDir.absolutePath
        )
        assertFalse("构造时不应创建目录", downloader.runtimeDownloadsDir.exists())
        assertTrue(downloader.downloads.value.isEmpty())
    }

    @Test
    fun `default runtime directory is stable and non blank`() {
        val dir = RomDownloader.defaultRuntimeDir()
        assertNotNull(dir)
        assertTrue(dir.absolutePath.isNotBlank())
    }
}
