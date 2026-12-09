package com.morchid.ecardledger.ui

import android.os.Build

/**
 * 手机系统（ROM）识别与分机型权限教学。
 *
 * 不同国产系统把「无障碍」「自启动」「省电策略」「受限设置」藏在不同菜单下，
 * 自动识别当前系统后直接给出该机型的准确路径，并允许用户在界面上手动切换查看其他品牌。
 */
enum class DeviceRom(val label: String, val shortLabel: String) {
    HYPEROS("小米 HyperOS", "小米 HyperOS"),
    MIUI("小米 / 红米 MIUI", "小米 MIUI"),
    HARMONY("华为 HarmonyOS / EMUI", "华为"),
    MAGIC("荣耀 MagicOS", "荣耀"),
    COLOROS("OPPO / 一加 ColorOS", "OPPO/一加"),
    ORIGINOS("vivo / iQOO OriginOS", "vivo/iQOO"),
    ONEUI("三星 One UI", "三星"),
    FLYME("魅族 Flyme", "魅族"),
    GENERIC("原生 Android / 其他", "其他安卓"),
}

data class RomGuide(
    val rom: DeviceRom,
    val sdkInt: Int,
    val androidRelease: String,
    /** Android 13+ 侧载安装应用开启通知/无障碍前通常需要先放行「受限设置」 */
    val needsRestrictedSettings: Boolean,
    /** 解锁受限设置的准确路径说明 */
    val restrictedSettingsPath: String,
    /** 放行受限设置的 3 步操作（先干嘛 → 按哪个按钮 → 再干嘛） */
    val restrictedSettingsSteps: List<String>,
    /** 开启通知使用权的简明步骤 */
    val notificationSteps: List<String>,
    /** 无障碍服务在当前系统里的精确两级入口名称 */
    val accessibilityPath: String,
    /** 后台防杀（自启动 + 省电）步骤 */
    val keepAliveSteps: List<String>,
    /** 是否展示品牌自启动直达按钮 */
    val supportsAutostartShortcut: Boolean,
) {
    val systemBadge: String
        get() = if (androidRelease.isNotBlank()) {
            "${rom.label} · Android $androidRelease"
        } else {
            rom.label
        }
}

object DeviceRomGuide {

    /** 识别当前设备所属系统（在 JVM/Robolectric 下自动安全兜底） */
    fun detectCurrent(): DeviceRom = detect(
        manufacturer = Build.MANUFACTURER.orEmpty(),
        brand = Build.BRAND.orEmpty(),
        display = Build.DISPLAY.orEmpty(),
        prop = ::readSystemProperty,
    )

    /** 纯函数：便于单元测试覆盖各品牌与版本识别 */
    internal fun detect(
        manufacturer: String,
        brand: String,
        display: String,
        prop: (String) -> String = { "" },
    ): DeviceRom {
        val m = manufacturer.lowercase()
        val b = brand.lowercase()
        val d = display.lowercase()

        val hyperVer = prop("ro.mi.os.version.name")
        val hyperInc = prop("ro.mi.os.version.incremental")
        val miuiVer = prop("ro.miui.ui.version.name")
        if (hyperVer.isNotBlank() || hyperInc.isNotBlank() ||
            miuiVer.startsWith("V816", ignoreCase = true) ||
            miuiVer.startsWith("OS", ignoreCase = true)
        ) {
            return DeviceRom.HYPEROS
        }
        if (miuiVer.isNotBlank() || "xiaomi" in m || "redmi" in b || "poco" in b || "xiaomi" in b) {
            return DeviceRom.MIUI
        }

        val magicVer = prop("ro.build.version.magic")
        if (magicVer.isNotBlank() || "honor" in m || "honor" in b) {
            return DeviceRom.MAGIC
        }

        val emuiVer = prop("ro.build.version.emui")
        val harmonyVer = prop("hw_sc.build.platform.version")
        if (harmonyVer.isNotBlank() || emuiVer.isNotBlank() || "huawei" in m || "huawei" in b) {
            return DeviceRom.HARMONY
        }

        val oplusVer = prop("ro.build.version.oplusrom")
        val oppoVer = prop("ro.build.version.opporom")
        if (oplusVer.isNotBlank() || oppoVer.isNotBlank() ||
            "oppo" in m || "oneplus" in m || "realme" in m ||
            "oppo" in b || "oneplus" in b || "realme" in b
        ) {
            return DeviceRom.COLOROS
        }

        val vivoVer = prop("ro.vivo.os.version")
        if (vivoVer.isNotBlank() || "vivo" in m || "iqoo" in m || "vivo" in b || "iqoo" in b) {
            return DeviceRom.ORIGINOS
        }

        if ("samsung" in m || "samsung" in b) {
            return DeviceRom.ONEUI
        }

        if ("flyme" in d || "meizu" in m || "meizu" in b) {
            return DeviceRom.FLYME
        }

        return DeviceRom.GENERIC
    }

    fun guideFor(
        rom: DeviceRom = detectCurrent(),
        sdkInt: Int = Build.VERSION.SDK_INT,
        androidRelease: String = Build.VERSION.RELEASE.orEmpty(),
    ): RomGuide {
        val restricted = sdkInt >= Build.VERSION_CODES.TIRAMISU
        fun buildRestrictedSteps(step2Action: String): List<String> = listOf(
            "先点下方「① 试开通知」或「① 试开无障碍」：如果开关能直接打开就不用解锁；如果灰掉并提示「受限设置」，返回本页看第 2 步。",
            step2Action,
            "返回本页后再点「通知使用权」或「无障碍」，此时开关已解锁，直接打开即可。",
        )
        return when (rom) {
            DeviceRom.HYPEROS -> RomGuide(
                rom = rom,
                sdkInt = sdkInt,
                androidRelease = androidRelease,
                needsRestrictedSettings = restricted,
                restrictedSettingsPath = "点「受限设置」进入应用信息，在页面底部（或右上角 ⋮）打开「允许受限设置」。",
                restrictedSettingsSteps = buildRestrictedSteps(
                    "点「② 打开应用信息」，将页面滑到最底部打开「允许受限设置」（部分版本在右上角 ⋮ 菜单里），按提示验证锁屏密码。",
                ),
                notificationSteps = listOf(
                    "点上方按钮直达「我的账本」开关页，打开「允许通知使用权」。",
                    "如果开关呈灰色无法点击，先点「受限设置」放行后再回来开启。",
                    "点下方按钮确认微信、支付宝的系统通知和 App 内「新消息通知」已打开。",
                ),
                accessibilityPath = "已下载的应用 → 我的账本（支付页自动记账）→ 打开开关（若未直达，在辅助功能页滑到底部）",
                keepAliveSteps = listOf(
                    "点「去开自启动」，打开「我的账本」自启动开关。",
                    "点「忽略电池优化」选「允许」，或在应用信息 → 省电策略设为「无限制」。",
                    "如更新 App 后自动记账暂停，关闭再重新打开一次通知使用权或无障碍即可恢复。",
                ),
                supportsAutostartShortcut = true,
            )

            DeviceRom.MIUI -> RomGuide(
                rom = rom,
                sdkInt = sdkInt,
                androidRelease = androidRelease,
                needsRestrictedSettings = restricted,
                restrictedSettingsPath = "点「受限设置」进入应用信息，点击右上角 ⋮ 或页面底部打开「允许受限设置」。",
                restrictedSettingsSteps = buildRestrictedSteps(
                    "点「② 打开应用信息」，在页面底部或右上角 ⋮ 打开「允许受限设置」，并验证锁屏密码。",
                ),
                notificationSteps = listOf(
                    "点上方按钮直达「我的账本」通知使用权开关，打开并确认提示。",
                    "若提示受限设置，先点「受限设置」解锁后再开启。",
                    "确认微信、支付宝的系统通知和「新消息通知」均已开启。",
                ),
                accessibilityPath = "已下载的应用 → 我的账本（支付页自动记账）→ 打开开关（若未直达，在辅助功能页滑到底部）",
                keepAliveSteps = listOf(
                    "点「去开自启动」，开启「我的账本」自启动权限。",
                    "在应用信息 → 省电策略中选择「无限制」。",
                    "可在多任务界面下拉锁定「我的账本」，避免后台被清理。",
                ),
                supportsAutostartShortcut = true,
            )

            DeviceRom.HARMONY -> RomGuide(
                rom = rom,
                sdkInt = sdkInt,
                androidRelease = androidRelease,
                needsRestrictedSettings = restricted,
                restrictedSettingsPath = "点「受限设置」进入应用信息，点击右上角 ⋮ →「允许受限设置」。",
                restrictedSettingsSteps = buildRestrictedSteps(
                    "点「② 打开应用信息」，点击右上角「⋮」→「允许受限设置」，并验证锁屏密码。",
                ),
                notificationSteps = listOf(
                    "点上方按钮打开通知使用权，找到「我的账本」并开启。",
                    "确认微信、支付宝的通知管理已开启，且允许显示通知详情。",
                ),
                accessibilityPath = "已安装的服务 → 我的账本（支付页自动记账）→ 打开开关",
                keepAliveSteps = listOf(
                    "点「去开自启动」进入应用启动管理，关闭「我的账本」的自动管理。",
                    "手动打开三项开关：允许自启动、允许关联启动、允许后台活动。",
                    "点「忽略电池优化」，将「我的账本」设为「不允许优化」。",
                ),
                supportsAutostartShortcut = true,
            )

            DeviceRom.MAGIC -> RomGuide(
                rom = rom,
                sdkInt = sdkInt,
                androidRelease = androidRelease,
                needsRestrictedSettings = restricted,
                restrictedSettingsPath = "点「受限设置」进入应用信息，点击右上角 ⋮ →「允许受限设置」。",
                restrictedSettingsSteps = buildRestrictedSteps(
                    "点「② 打开应用信息」，点击右上角「⋮」→「允许受限设置」，并验证锁屏密码。",
                ),
                notificationSteps = listOf(
                    "点上方按钮打开通知使用权，开启「我的账本」。",
                    "确认微信、支付宝通知权限及 App 内「新消息通知」处于开启状态。",
                ),
                accessibilityPath = "已安装的服务 → 我的账本（支付页自动记账）→ 打开开关",
                keepAliveSteps = listOf(
                    "点「去开自启动」进入应用启动管理，关闭自动管理并打开自启动与后台活动。",
                    "点「忽略电池优化」，选择「不允许」优化本应用。",
                ),
                supportsAutostartShortcut = true,
            )

            DeviceRom.COLOROS -> RomGuide(
                rom = rom,
                sdkInt = sdkInt,
                androidRelease = androidRelease,
                needsRestrictedSettings = restricted,
                restrictedSettingsPath = "点「受限设置」进入应用信息，点击右上角 ⋮ →「允许受限设置」。",
                restrictedSettingsSteps = buildRestrictedSteps(
                    "点「② 打开应用信息」，点击右上角「⋮」→「允许受限设置」，并验证锁屏密码。",
                ),
                notificationSteps = listOf(
                    "点上方按钮打开通知使用权，开启「我的账本」。",
                    "若提示受限设置，先点「受限设置」放行后再开启。",
                    "确认微信、支付宝的系统通知和 App 内消息通知均已开启。",
                ),
                accessibilityPath = "已下载的应用 → 我的账本（支付页自动记账）→ 打开开关",
                keepAliveSteps = listOf(
                    "点「去开自启动」，允许「我的账本」自启动。",
                    "在应用信息 → 耗电管理中打开「允许完全后台行为」。",
                ),
                supportsAutostartShortcut = true,
            )

            DeviceRom.ORIGINOS -> RomGuide(
                rom = rom,
                sdkInt = sdkInt,
                androidRelease = androidRelease,
                needsRestrictedSettings = restricted,
                restrictedSettingsPath = "点「受限设置」进入应用信息，在右上角 ⋮ 或页面底部打开「允许受限设置」。",
                restrictedSettingsSteps = buildRestrictedSteps(
                    "点「② 打开应用信息」，在右上角「⋮」或页面底部打开「允许受限设置」，并验证锁屏密码。",
                ),
                notificationSteps = listOf(
                    "点上方按钮进入通知使用权，开启「我的账本」。",
                    "若按钮置灰，先点「受限设置」放行后再回来开启。",
                    "确认微信、支付宝通知权限及 App 内消息提醒均已打开。",
                ),
                accessibilityPath = "已下载的服务 → 我的账本（支付页自动记账）→ 打开开关",
                keepAliveSteps = listOf(
                    "点「去开自启动」，允许「我的账本」自启动。",
                    "在应用信息 → 耗电管理中允许「后台高耗电」。",
                ),
                supportsAutostartShortcut = true,
            )

            DeviceRom.ONEUI -> RomGuide(
                rom = rom,
                sdkInt = sdkInt,
                androidRelease = androidRelease,
                needsRestrictedSettings = restricted,
                restrictedSettingsPath = "点「受限设置」进入应用信息，点击右上角 ⋮ →「允许受限设置」。",
                restrictedSettingsSteps = buildRestrictedSteps(
                    "点「② 打开应用信息」，点击右上角「⋮」→「允许受限设置」，并验证锁屏密码。",
                ),
                notificationSteps = listOf(
                    "点上方按钮打开通知使用权，开启「我的账本」。",
                    "确认微信、支付宝通知权限及 App 内消息提醒均已开启。",
                ),
                accessibilityPath = "已安装的应用程序 → 我的账本（支付页自动记账）→ 打开开关",
                keepAliveSteps = listOf(
                    "点「忽略电池优化」选「允许」，或在应用信息 → 电池中设为「不受限制」。",
                    "在「设备维护 → 电池 → 后台使用限制」里避免将「我的账本」加入休眠列表。",
                ),
                supportsAutostartShortcut = false,
            )

            DeviceRom.FLYME -> RomGuide(
                rom = rom,
                sdkInt = sdkInt,
                androidRelease = androidRelease,
                needsRestrictedSettings = restricted,
                restrictedSettingsPath = "点「受限设置」进入应用信息，打开「允许受限设置」。",
                restrictedSettingsSteps = buildRestrictedSteps(
                    "点「② 打开应用信息」，找到并打开「允许受限设置」，按提示验证锁屏密码。",
                ),
                notificationSteps = listOf(
                    "点上方按钮进入通知使用权，开启「我的账本」。",
                    "确认微信、支付宝系统通知与 App 内消息通知均已开启。",
                ),
                accessibilityPath = "已下载的应用 → 我的账本（支付页自动记账）→ 打开开关",
                keepAliveSteps = listOf(
                    "在应用信息 → 权限管理中将后台管理设为「允许后台运行」。",
                    "点「忽略电池优化」选「允许」。",
                ),
                supportsAutostartShortcut = true,
            )

            DeviceRom.GENERIC -> RomGuide(
                rom = rom,
                sdkInt = sdkInt,
                androidRelease = androidRelease,
                needsRestrictedSettings = restricted,
                restrictedSettingsPath = "点「受限设置」进入应用信息，点击右上角 ⋮ →「允许受限设置」。",
                restrictedSettingsSteps = buildRestrictedSteps(
                    "点「② 打开应用信息」，点击右上角「⋮」→「允许受限设置」，并验证锁屏密码。",
                ),
                notificationSteps = listOf(
                    "点上方按钮进入通知使用权，开启「我的账本」。",
                    "确认微信、支付宝系统通知与 App 内「新消息通知」均已开启。",
                ),
                accessibilityPath = "已下载的应用 → 我的账本（支付页自动记账）→ 打开开关",
                keepAliveSteps = listOf(
                    "点「忽略电池优化」选「允许」，或在应用信息 → 电池用量中选择「不受限制」。",
                ),
                supportsAutostartShortcut = false,
            )
        }
    }

    private fun readSystemProperty(key: String): String = runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        val get = cls.getMethod("get", String::class.java, String::class.java)
        (get.invoke(null, key, "") as? String).orEmpty().trim()
    }.getOrDefault("")
}
