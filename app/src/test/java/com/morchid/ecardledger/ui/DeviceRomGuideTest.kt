package com.morchid.ecardledger.ui

import android.content.ComponentName
import android.os.Build
import android.provider.Settings
import com.morchid.ecardledger.accessibility.PaymentAccessibilityService
import com.morchid.ecardledger.notification.PaymentNotificationService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceRomGuideTest {

    @Test
    fun `能准确区分 HyperOS、MIUI、华为、荣耀、OPPO、vivo、三星、魅族与原生安卓`() {
        assertEquals(
            DeviceRom.HYPEROS,
            DeviceRomGuide.detect("Xiaomi", "Redmi", "OS3.0") { key ->
                if (key == "ro.mi.os.version.name") "OS3.0" else ""
            },
        )
        assertEquals(
            DeviceRom.MIUI,
            DeviceRomGuide.detect("Xiaomi", "Xiaomi", "TKQ1") { key ->
                if (key == "ro.miui.ui.version.name") "V14" else ""
            },
        )
        assertEquals(
            DeviceRom.HARMONY,
            DeviceRomGuide.detect("HUAWEI", "HUAWEI", "ALN-AL00") { key ->
                if (key == "hw_sc.build.platform.version") "4.2.0" else ""
            },
        )
        assertEquals(
            DeviceRom.MAGIC,
            DeviceRomGuide.detect("HONOR", "HONOR", "MagicOS") { key ->
                if (key == "ro.build.version.magic") "8.0" else ""
            },
        )
        assertEquals(
            DeviceRom.COLOROS,
            DeviceRomGuide.detect("OnePlus", "OnePlus", "PJZ110"),
        )
        assertEquals(
            DeviceRom.ORIGINOS,
            DeviceRomGuide.detect("vivo", "iQOO", "PD2324"),
        )
        assertEquals(
            DeviceRom.ONEUI,
            DeviceRomGuide.detect("samsung", "samsung", "UP1A"),
        )
        assertEquals(
            DeviceRom.FLYME,
            DeviceRomGuide.detect("Meizu", "meizu", "Flyme 10"),
        )
        assertEquals(
            DeviceRom.GENERIC,
            DeviceRomGuide.detect("Google", "google", "AP2A"),
        )
    }

    @Test
    fun `不同品牌返回对应的准确无障碍路径与受限设置提示`() {
        val hyper = DeviceRomGuide.guideFor(DeviceRom.HYPEROS, sdkInt = Build.VERSION_CODES.TIRAMISU, androidRelease = "16")
        assertTrue(hyper.needsRestrictedSettings)
        assertTrue(hyper.supportsAutostartShortcut)
        assertTrue(hyper.accessibilityPath.contains("已下载的应用"))

        val vivo = DeviceRomGuide.guideFor(DeviceRom.ORIGINOS, sdkInt = Build.VERSION_CODES.S, androidRelease = "12")
        assertFalse("Android 12 不应提示 Android 13+ 受限设置", vivo.needsRestrictedSettings)
        assertTrue(vivo.accessibilityPath.contains("已下载的服务"))

        val huawei = DeviceRomGuide.guideFor(DeviceRom.HARMONY, sdkInt = 34, androidRelease = "14")
        assertTrue(huawei.accessibilityPath.contains("已安装的服务"))

        val samsung = DeviceRomGuide.guideFor(DeviceRom.ONEUI, sdkInt = 34, androidRelease = "14")
        assertFalse(samsung.supportsAutostartShortcut)
        assertTrue(samsung.accessibilityPath.contains("已安装的应用程序"))
    }

    @Test
    fun `权限跳转器按 Android 版本构造直达 Intent 与逐级兜底链`() {
        val notifComp = ComponentName("com.morchid.ecardledger", PaymentNotificationService::class.java.name)
        val notifApi34 = SystemSettingsNavigator.buildNotificationAccessIntents(notifComp, sdkInt = 34)
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, notifApi34[0].action)
        assertEquals(
            notifComp.flattenToString(),
            notifApi34[0].getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME),
        )
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, notifApi34[1].action)

        val notifApi29 = SystemSettingsNavigator.buildNotificationAccessIntents(notifComp, sdkInt = 29)
        assertEquals(1, notifApi29.size)
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, notifApi29[0].action)

        // 电池优化：未豁免优先走一键弹窗，已豁免走列表页，最后兜底应用信息页
        val batteryNotExempt = SystemSettingsNavigator.buildBatteryOptimizationIntents(
            "com.morchid.ecardledger",
            alreadyExempt = false,
        )
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, batteryNotExempt[0].action)
        assertEquals("package:com.morchid.ecardledger", batteryNotExempt[0].dataString)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, batteryNotExempt[1].action)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, batteryNotExempt[2].action)

        val batteryExempt = SystemSettingsNavigator.buildBatteryOptimizationIntents(
            "com.morchid.ecardledger",
            alreadyExempt = true,
        )
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, batteryExempt[0].action)

        // 无障碍：通用机型带高亮参数；HyperOS / MIUI 优先直达「已下载的应用」Fragment 并逐级兜底
        val a11yComp = ComponentName("com.morchid.ecardledger", PaymentAccessibilityService::class.java.name)
        val a11yGeneric = SystemSettingsNavigator.buildAccessibilityIntents(a11yComp, DeviceRom.GENERIC)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, a11yGeneric[0].action)
        assertEquals(a11yComp.flattenToString(), a11yGeneric[0].getStringExtra(":settings:fragment_args_key"))

        val a11yHyper = SystemSettingsNavigator.buildAccessibilityIntents(a11yComp, DeviceRom.HYPEROS)
        assertEquals(3, a11yHyper.size)
        assertEquals("com.android.settings", a11yHyper[0].component?.packageName)
        assertEquals("com.android.settings.SubSettings", a11yHyper[0].component?.className)
        assertEquals(
            "com.android.settings.accessibility.InstalledAccessibilityService",
            a11yHyper[0].getStringExtra(":settings:show_fragment"),
        )
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, a11yHyper[1].action)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, a11yHyper[2].action)

        // 使用情况访问直达带包名 URI
        val usage = SystemSettingsNavigator.buildUsageAccessIntents("com.morchid.ecardledger")
        assertEquals(Settings.ACTION_USAGE_ACCESS_SETTINGS, usage[0].action)
        assertEquals("package:com.morchid.ecardledger", usage[0].dataString)

        // 品牌自启动兜底到应用信息页
        val miuiAuto = SystemSettingsNavigator.buildAutostartIntents(DeviceRom.HYPEROS, "com.morchid.ecardledger")
        assertTrue(miuiAuto.size >= 3)
        assertEquals("com.miui.securitycenter", miuiAuto[0].component?.packageName)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, miuiAuto.last().action)

        // 微信通知直达
        val wxNotif = SystemSettingsNavigator.buildAppNotificationIntents(SystemSettingsNavigator.PKG_WECHAT)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, wxNotif[0].action)
        assertEquals(SystemSettingsNavigator.PKG_WECHAT, wxNotif[0].getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }
}
