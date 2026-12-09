package com.morchid.ecardledger.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import com.morchid.ecardledger.accessibility.PaymentAccessibilityService
import com.morchid.ecardledger.notification.PaymentNotificationService

/**
 * 系统权限页精准直达跳转器。
 *
 * 设计原则：
 * - 优先走 Android 官方直达目标页（本应用通知开关详情、一键电池优化弹窗、带包名使用情况页、
 *   高亮定位的无障碍页、品牌自启动页、微信/支付宝通知设置页）；
 * - 每一项都具备逐级兜底，遇到不同 ROM 裁剪或权限拒绝时平稳退回通用设置页或应用信息页，绝不闪退。
 */
object SystemSettingsNavigator {

    const val PKG_WECHAT = "com.tencent.mm"
    const val PKG_ALIPAY = "com.eg.android.AlipayGphone"

    private const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
    private const val EXTRA_SHOW_FRAGMENT = ":settings:show_fragment"
    private const val EXTRA_SHOW_FRAGMENT_ARGUMENTS = ":settings:show_fragment_args"
    private const val EXTRA_SHOW_FRAGMENT_TITLE = ":settings:show_fragment_title"
    private const val MIUI_INSTALLED_ACCESSIBILITY_FRAGMENT =
        "com.android.settings.accessibility.InstalledAccessibilityService"

    /** 通知使用权：Android 11+ 优先直达「我的账本」开关详情页，否则打开带高亮提示的列表页 */
    fun openNotificationAccess(context: Context): Boolean {
        val component = ComponentName(context, PaymentNotificationService::class.java)
        val candidates = buildNotificationAccessIntents(component, Build.VERSION.SDK_INT)
        return launchFirst(context, candidates)
    }

    internal fun buildNotificationAccessIntents(
        component: ComponentName,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): List<Intent> {
        val list = ArrayList<Intent>(2)
        if (sdkInt >= Build.VERSION_CODES.R) {
            list += Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
            }
        }
        list += Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).withHighlightKey(
            component.flattenToString(),
        )
        return list
    }

    /** 忽略电池优化：未豁免时优先弹系统一键「允许」确认框，已豁免或不支持时退回列表/应用信息页 */
    fun openBatteryOptimization(context: Context): Boolean {
        val alreadyExempt = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)
        val candidates = buildBatteryOptimizationIntents(context.packageName, alreadyExempt)
        return launchFirst(context, candidates)
    }

    internal fun buildBatteryOptimizationIntents(
        packageName: String,
        alreadyExempt: Boolean,
    ): List<Intent> {
        val list = ArrayList<Intent>(3)
        if (!alreadyExempt) {
            list += Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName"),
            )
        }
        list += Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        list += appDetailsIntent(packageName)
        return list
    }

    /**
     * 无障碍设置：
     * - 小米 HyperOS / MIUI 优先直达「已下载的应用」列表页（跳过「辅助功能」顶部的快捷手势/悬浮球等选项）；
     * - 其他机型或直达失败时退回带标准组件高亮参数的 `ACTION_ACCESSIBILITY_SETTINGS`。
     */
    fun openAccessibilitySettings(
        context: Context,
        rom: DeviceRom = DeviceRomGuide.detectCurrent(),
    ): Boolean {
        val component = ComponentName(context, PaymentAccessibilityService::class.java)
        return launchFirst(context, buildAccessibilityIntents(component, rom))
    }

    internal fun buildAccessibilityIntents(
        component: ComponentName,
        rom: DeviceRom = DeviceRom.GENERIC,
    ): List<Intent> {
        val list = ArrayList<Intent>(3)
        if (rom == DeviceRom.HYPEROS || rom == DeviceRom.MIUI) {
            list += Intent().apply {
                setComponent(ComponentName("com.android.settings", "com.android.settings.SubSettings"))
                putExtra(EXTRA_SHOW_FRAGMENT, MIUI_INSTALLED_ACCESSIBILITY_FRAGMENT)
                putExtra(EXTRA_SHOW_FRAGMENT_TITLE, "已下载的应用")
                withHighlightKey(component.flattenToString())
            }
        }
        list += Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).withHighlightKey(component.flattenToString())
        list += Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        return list
    }

    /** 使用情况访问：优先带包名直达本应用开关页 */
    fun openUsageAccess(context: Context): Boolean =
        launchFirst(context, buildUsageAccessIntents(context.packageName))

    internal fun buildUsageAccessIntents(packageName: String): List<Intent> = listOf(
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", packageName, null)),
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
    )

    /** 应用信息页（Android 13+ 解锁「受限设置」和查看省电/自启动入口） */
    fun openAppDetails(context: Context): Boolean =
        launchFirst(context, listOf(appDetailsIntent(context.packageName)))

    /** 品牌自启动管理页（按当前 ROM 依次尝试公开入口，最后平稳兜底到本应用信息页） */
    fun openAutostartSettings(context: Context, rom: DeviceRom = DeviceRomGuide.detectCurrent()): Boolean =
        launchFirst(context, buildAutostartIntents(rom, context.packageName))

    internal fun buildAutostartIntents(rom: DeviceRom, packageName: String): List<Intent> {
        val list = ArrayList<Intent>(4)
        when (rom) {
            DeviceRom.HYPEROS, DeviceRom.MIUI -> {
                list += Intent().setComponent(
                    ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity",
                    ),
                )
                list += Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT)
            }
            DeviceRom.HARMONY -> {
                list += Intent().setComponent(
                    ComponentName(
                        "com.huawei.systemmanager",
                        "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                    ),
                )
                list += Intent().setComponent(
                    ComponentName(
                        "com.huawei.systemmanager",
                        "com.huawei.systemmanager.optimize.process.ProtectActivity",
                    ),
                )
            }
            DeviceRom.MAGIC -> {
                list += Intent().setComponent(
                    ComponentName(
                        "com.hihonor.systemmanager",
                        "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                    ),
                )
                list += Intent().setComponent(
                    ComponentName(
                        "com.huawei.systemmanager",
                        "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                    ),
                )
            }
            DeviceRom.COLOROS -> {
                list += Intent().setComponent(
                    ComponentName(
                        "com.oplus.safecenter",
                        "com.oplus.safecenter.startupapp.StartupAppListActivity",
                    ),
                )
                list += Intent().setComponent(
                    ComponentName(
                        "com.coloros.safecenter",
                        "com.coloros.safecenter.startupapp.StartupAppListActivity",
                    ),
                )
            }
            DeviceRom.ORIGINOS -> {
                list += Intent().setComponent(
                    ComponentName(
                        "com.vivo.permissionmanager",
                        "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                    ),
                )
                list += Intent().setComponent(
                    ComponentName(
                        "com.iqoo.secure",
                        "com.iqoo.secure.ui.phoneoptimize.BgStartUpManagerActivity",
                    ),
                )
            }
            DeviceRom.FLYME -> {
                list += Intent().setComponent(
                    ComponentName(
                        "com.meizu.safe",
                        "com.meizu.safe.permission.SmartBGActivity",
                    ),
                )
            }
            DeviceRom.ONEUI, DeviceRom.GENERIC -> Unit
        }
        list += appDetailsIntent(packageName)
        return list
    }

    /** 直达微信 / 支付宝的系统通知设置页（Android 8+ 公开 API） */
    fun openAppNotificationSettings(context: Context, targetPackage: String): Boolean =
        launchFirst(context, buildAppNotificationIntents(targetPackage))

    internal fun buildAppNotificationIntents(targetPackage: String): List<Intent> = listOf(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, targetPackage)
        },
        appDetailsIntent(targetPackage),
    )

    private fun appDetailsIntent(packageName: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

    private fun Intent.withHighlightKey(key: String): Intent = apply {
        val bundle = Bundle().apply { putString(EXTRA_FRAGMENT_ARG_KEY, key) }
        putExtra(EXTRA_FRAGMENT_ARG_KEY, key)
        putExtra(EXTRA_SHOW_FRAGMENT_ARGUMENTS, bundle)
    }

    private fun launchFirst(context: Context, intents: List<Intent>): Boolean {
        for (raw in intents) {
            val intent = Intent(raw).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) {
                return true
            }
        }
        return false
    }
}
