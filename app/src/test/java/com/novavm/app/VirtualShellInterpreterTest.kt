package com.novavm.app

import com.novavm.app.data.DevicePresets
import com.novavm.app.data.ExtendedDeviceIdentity
import com.novavm.app.data.GmsConfig
import com.novavm.app.data.LocationPresets
import com.novavm.app.data.RootXposedConfig
import com.novavm.app.data.VirtualLocationMode
import com.novavm.app.data.VirtualSensorConfig
import com.novavm.app.data.VmArchitecture
import com.novavm.app.data.VmHardwareConfig
import com.novavm.app.data.VmProfile
import com.novavm.app.overlay.VirtualShellInterpreter
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [VirtualShellInterpreter] 的 JVM 单元测试。
 *
 * 该解释器刻意不依赖 Android 框架类，因此这些用例无需 Robolectric / 设备即可
 * 直接跑在 Gradle 的 `test` 任务里。
 */
class VirtualShellInterpreterTest {

    @get:Rule
    val temp = TemporaryFolder()

    // ------------------------------------------------------------- fixtures

    private fun profile(
        architecture: VmArchitecture = VmArchitecture.ARM64,
        rootEnabled: Boolean = false,
        ramMb: Int = 4096
    ): VmProfile = VmProfile.create(
        name = "Pixel 8 Pro 沙盒",
        architecture = architecture,
        hardware = VmHardwareConfig(ramMb = ramMb),
        deviceSpoof = DevicePresets.pixel8Pro.copy(
            model = "Pixel 8 Pro",
            brand = "google",
            manufacturer = "Google",
            imei = "356938035643809",
            androidId = "9774d56d682e549c",
            wifiMac = "02:1a:2b:3c:4d:5e"
        ),
        rootXposed = RootXposedConfig(rootEnabled = rootEnabled, xposedEnabled = rootEnabled),
        virtualLocation = LocationPresets.shanghaiLujiazui,
        extendedIdentity = ExtendedDeviceIdentity(
            imsi = "460001234567890",
            iccid = "89860012345678901234",
            gaid = "0f8c1b7e-6d5a-4a3b-9c22-1d2e3f405162",
            serialNumber = "R58M12ABCDEF",
            phoneNumber = "13800138000",
            carrierName = "中国移动",
            mccMnc = "46000",
            wifiSsid = "CMCC-7F2A",
            wifiBssid = "02:11:22:33:44:55",
            bluetoothMac = "02:aa:bb:cc:dd:ee"
        ),
        gms = GmsConfig(enabled = true)
    )

    private fun sh(
        command: String,
        vm: VmProfile = profile(),
        sharedDir: File? = null
    ): String = VirtualShellInterpreter.execute(command, vm, sharedDir)

    // ------------------------------------------------------------- help

    @Test
    fun `help lists the built-in guest commands`() {
        val output = sh("help")
        assertTrue(output.contains("help"))
        assertTrue(output.contains("uname"))
        assertTrue(output.contains("getprop"))
        assertTrue(output.contains("gps"))
        assertTrue(output.contains("battery"))
        assertTrue(output.contains("ls"))
    }

    @Test
    fun `blank command produces no output`() {
        assertEquals("", sh("   "))
    }

    // ------------------------------------------------------------- uname

    @Test
    fun `uname without flags prints just the kernel name`() {
        assertEquals("Linux", sh("uname"))
    }

    @Test
    fun `uname -a reports the arm64 machine for an ARM64 profile`() {
        val output = sh("uname -a", profile(architecture = VmArchitecture.ARM64))
        assertTrue(output.startsWith("Linux localhost "))
        assertTrue(output.contains("aarch64"))
        assertFalse(output.contains("x86_64"))
    }

    @Test
    fun `uname -a reports the x86_64 machine for an X86 profile`() {
        val output = sh("uname -a", profile(architecture = VmArchitecture.X86_64))
        assertTrue(output.contains("x86_64"))
        assertFalse(output.contains("aarch64"))
    }

    // ------------------------------------------------------------- id

    @Test
    fun `id reports root when root is enabled`() {
        val output = sh("id", profile(rootEnabled = true))
        assertTrue(output.startsWith("uid=0(root) gid=0(root)"))
        assertFalse(output.contains("uid=2000(shell)"))
    }

    @Test
    fun `id reports the shell user when root is disabled`() {
        val output = sh("id", profile(rootEnabled = false))
        assertTrue(output.startsWith("uid=2000(shell) gid=2000(shell)"))
        assertFalse(output.contains("uid=0(root)"))
    }

    @Test
    fun `whoami follows the same identity as id`() {
        val root = sh("whoami", profile(rootEnabled = true))
        val shell = sh("whoami", profile(rootEnabled = false))
        assertEquals(sh("id", profile(rootEnabled = true)), root)
        assertEquals(sh("id", profile(rootEnabled = false)), shell)
    }

    // ------------------------------------------------------------- getprop

    @Test
    fun `getprop returns the spoofed model`() {
        assertEquals("Pixel 8 Pro", sh("getprop ro.product.model"))
    }

    @Test
    fun `getprop returns the spoofed brand`() {
        assertEquals("google", sh("getprop ro.product.brand"))
    }

    @Test
    fun `getprop returns the build fingerprint`() {
        val output = sh("getprop ro.build.fingerprint")
        assertEquals(DevicePresets.pixel8Pro.buildFingerprint, output)
        assertTrue(output.contains("/husky/"))
    }

    @Test
    fun `getprop without a key dumps every property`() {
        val output = sh("getprop")
        assertTrue(output.contains("[ro.product.model]: [Pixel 8 Pro]"))
        assertTrue(output.contains("[ro.product.brand]: [google]"))
        assertTrue(output.contains("[ro.build.fingerprint]"))
        assertTrue(output.contains("[persist.novavm.root]: [0]"))
        assertTrue(output.contains("[persist.novavm.gms]: [1]"))
        assertTrue(output.contains("[persist.novavm.gps.lat]: [31.239700]"))
        assertTrue(output.contains("[persist.novavm.gps.lon]: [121.499800]"))
    }

    @Test
    fun `getprop exposes the novavm root flag`() {
        assertEquals("1", sh("getprop persist.novavm.root", profile(rootEnabled = true)))
        assertEquals("0", sh("getprop persist.novavm.root", profile(rootEnabled = false)))
    }

    @Test
    fun `getprop returns an empty line for an unknown key`() {
        assertEquals("", sh("getprop ro.unknown.prop"))
    }

    // ------------------------------------------------------------- gps

    @Test
    fun `gps prints the configured virtual fix`() {
        val output = sh("gps")
        assertTrue(output.contains("虚拟定位：已开启"))
        assertTrue(output.contains("上海 · 陆家嘴"))
        assertTrue(output.contains("31.239700"))
        assertTrue(output.contains("121.499800"))
        assertTrue(output.contains("STATIC"))
    }

    // ------------------------------------------------------------- free

    @Test
    fun `free -m reports the configured ram in megabytes`() {
        val output = sh("free -m", profile(ramMb = 4096))
        assertTrue(output.contains("Mem:"))
        assertTrue(output.contains("4096"))
        assertTrue(output.contains("Swap:"))
    }

    @Test
    fun `free without flags reports kilobytes`() {
        val output = sh("free", profile(ramMb = 2048))
        assertTrue(output.contains("Mem:"))
        assertTrue(output.contains((2048L * 1024L).toString()))
    }

    // ------------------------------------------------------------- battery

    @Test
    fun `battery prints the virtual override level charging state and temperature`() {
        val sensors = VirtualSensorConfig(
            batteryOverrideEnabled = true,
            batteryLevel = 42,
            batteryCharging = true,
            batteryTempC = 30.5f
        )
        val output = sh("battery", profile().copy(sensors = sensors))
        assertTrue(output.contains("42%"))
        assertTrue(output.contains("充电中"))
        assertTrue(output.contains("30.5°C"))
        assertTrue(output.contains("已启用虚拟电量"))
    }

    @Test
    fun `battery falls back to a full charge when the override is disabled`() {
        val sensors = VirtualSensorConfig(batteryOverrideEnabled = false, batteryLevel = 12)
        val output = sh("battery", profile().copy(sensors = sensors))
        assertTrue(output.contains("100%"))
        assertTrue(output.contains("未启用"))
    }

    // ------------------------------------------------------------- ls

    @Test
    fun `ls lists real files from the shared directory`() {
        val shared = temp.newFolder("novavm_share")
        temp.newFile("novavm_share/demo.txt").writeText("hello")
        temp.newFile("novavm_share/notes.md").writeText("# notes")

        val output = sh("ls", sharedDir = shared)

        assertTrue(output.contains("demo.txt"))
        assertTrue(output.contains("notes.md"))
    }

    @Test
    fun `ls accepts the guest mount path`() {
        val shared = temp.newFolder("mnt_share")
        temp.newFile("mnt_share/photo.jpg").writeText("jpeg")

        val output = sh("ls /mnt/novavm_share", sharedDir = shared)

        assertTrue(output.contains("photo.jpg"))
    }

    @Test
    fun `ls -l adds permissions and sizes`() {
        val shared = temp.newFolder("mnt_long")
        temp.newFile("mnt_long/report.pdf").writeText("0123456789")

        val output = sh("ls -l", sharedDir = shared)

        assertTrue(output.contains("-rw-r--r--"))
        assertTrue(output.contains("report.pdf"))
        assertTrue(output.contains("10"))
    }

    @Test
    fun `ls reports an unmounted directory when no shared dir is provided`() {
        val output = sh("ls")
        assertTrue(output.contains("/mnt/novavm_share"))
        assertTrue(output.contains("未挂载"))
    }

    // ------------------------------------------------------------- misc

    @Test
    fun `clear returns the clear sentinel`() {
        assertEquals(VirtualShellInterpreter.CLEAR_SENTINEL, sh("clear"))
    }

    @Test
    fun `unknown command prints the shell not-found message`() {
        val output = sh("foobar")
        assertEquals("sh: foobar: 未找到命令（输入 help 查看可用指令）", output)
    }

    @Test
    fun `unknown command keeps only the command name in the error`() {
        val output = sh("definitely-not-a-command --flag")
        assertTrue(output.startsWith("sh: definitely-not-a-command:"))
        assertTrue(output.contains("未找到命令"))
    }
}
