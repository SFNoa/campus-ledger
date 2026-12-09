package com.morchid.ecardledger.data.school

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/**
 * 一所学校的校园卡接入配置。
 *
 * 为什么要抽这一层：校园卡系统的差异基本集中在「地址 + 路径 + 表单/字段名」。
 * 把差异收敛成一个数据类之后：
 *  - 同一厂商（新中新 一卡通 + 金智 authserver 统一身份认证）的学校，
 *    通常**只需要新增一条配置**，代码不用改；
 *  - 完全不同的厂商，则实现 [CampusCardProvider] 接口（新的 class），
 *    在 [CampusCardProviders.of] 里分支即可。
 *
 * 诚实标注：
 *  - [verified] == true 表示已用真实账号跑通登录、查卡与查流水（目前为中南大学）；
 *  - [verified] == false 表示按同型高校公开域名套用「金智 CAS + 新中新 Berserker」标准模板，
 *    支持在 App 内直接「测试连接」、改用网页登录或按需微调高级路径参数。
 */
enum class LoginKind {
    /** 账号密码表单（金智 authserver 那种），App 可以代填或走网页登录 */
    CAS_FORM,

    /** 微信公众号网页授权，App **无法**代劳 */
    WECHAT_OAUTH,
}

data class SchoolProfile(
    val id: String,
    val displayName: String,

    /** 登录方式。不是 [LoginKind.CAS_FORM] 的，App 目前登不进去，别让用户白填一遍 */
    val loginKind: LoginKind = LoginKind.CAS_FORM,

    // ---------------- 统一身份认证（金智 authserver，国内高校大量在用） ----------------

    /** 认证服务器根地址，例如 https://ca.csu.edu.cn */
    val casBaseUrl: String,
    /** 登录页路径，金智默认 /authserver/login（部分高校为 /cas/login） */
    val casLoginPath: String = "/authserver/login",
    /**
     * 账号密码表单的 id。中南大学是 pwdFromId。
     * ⚠️ 这一项极其关键：登录页里可能有多个表单共用同一个 name，
     * 抓错表单会得到 401「认证失败」而且不计入密码错误次数，非常难查（我们踩过）。
     */
    val loginFormId: String = "pwdFromId",

    // ---------------- 校园卡站点 ----------------

    /** 校园卡站点根地址，例如 https://ecard.csu.edu.cn */
    val ecardBaseUrl: String,
    /** CAS 登录成功后回调到校园卡的服务地址（service 参数） */
    val ecardServiceUrl: String,
    /** 卡信息接口（含查询参数） */
    val cardUrl: String,
    /** 流水接口（不含查询参数） */
    val turnoverUrl: String,
    /** 流水接口的 synAccessSource 取值；有些部署不需要，置 null */
    val synAccessSource: String? = "pc",

    /**
     * 学校所在时区。服务端返回的时间字符串不带时区，必须按这个时区解析，
     * 否则设备时区一变，同步记录的时间戳就整体偏移（详见 [SchoolTime]）。
     */
    val timeZoneId: String = "Asia/Shanghai",

    /** 适配这所学校时踩过的坑、待确认项，写给后来者 */
    val notes: String = "",

    /** 是否已经过真实账号完整实测（未实测的同型预设与自定义学校必须为 false） */
    val verified: Boolean = false,

    /** 是否为用户自定义添加/微调的学校配置 */
    val custom: Boolean = false,
) {
    val casLoginUrl: String
        get() = casBaseUrl.trimEnd('/') +
            (if (casLoginPath.startsWith("/")) casLoginPath else "/$casLoginPath") +
            "?service=" +
            java.net.URLEncoder.encode(ecardServiceUrl, "UTF-8")
}

/**
 * 学校注册表。
 *
 * 内置：
 *  - 中南大学（已实测）
 *  - 一批同属「金智/CAS 统一身份认证 + 新中新 Berserker 一卡通」体系高校的标准模板（未实测，支持网页登录与一键微调）
 *
 * 用户自定义院校持久化在数据库 meta 中，通过 [resolve] 与内置列表动态合并。
 */
object SchoolRegistry {

    const val STANDARD_SERVICE_SUFFIX = "/berserker-auth/cas/login/wisedu"
    const val STANDARD_TARGET_SUFFIX = "/plat-pc/?name=loginTransit"
    const val STANDARD_CARD_SUFFIX = "/berserker-app/ykt/tsm/queryCard?scene=recharge&synAccessSource=pc"
    const val STANDARD_TURNOVER_SUFFIX = "/berserker-search/search/personal/turnover"

    /** 规范化站点根地址：补全 https://、去掉末尾斜杠；非法地址返回空串 */
    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val parsed = runCatching { URL(withScheme) }.getOrNull() ?: return ""
        if (parsed.protocol != "http" && parsed.protocol != "https") return ""
        if (parsed.host.isNullOrBlank()) return ""
        val portPart = if (parsed.port > 0) ":${parsed.port}" else ""
        return "${parsed.protocol}://${parsed.host}$portPart"
    }

    /**
     * 按「金智 CAS + 新中新 Berserker」标准模板生成一份 [SchoolProfile]。
     * 绝大多数同型高校只需填写统一身份认证域名和一卡通域名即可套用。
     */
    fun fromStandardTemplate(
        id: String,
        displayName: String,
        casBaseUrl: String,
        ecardBaseUrl: String,
        casLoginPath: String = "/authserver/login",
        loginFormId: String = "pwdFromId",
        ecardServiceUrl: String = "",
        cardUrl: String = "",
        turnoverUrl: String = "",
        synAccessSource: String? = "pc",
        timeZoneId: String = "Asia/Shanghai",
        notes: String = "金智 CAS + 新中新标准模板（未实测，若密码直登不匹配建议用网页登录或微调路径）",
        verified: Boolean = false,
        custom: Boolean = false,
    ): SchoolProfile {
        val casRoot = normalizeBaseUrl(casBaseUrl).ifEmpty { casBaseUrl.trim().trimEnd('/') }
        val ecardRoot = normalizeBaseUrl(ecardBaseUrl).ifEmpty { ecardBaseUrl.trim().trimEnd('/') }
        val normLoginPath = casLoginPath.trim().ifEmpty { "/authserver/login" }
            .let { if (it.startsWith("/")) it else "/$it" }
        val service = ecardServiceUrl.trim().ifEmpty {
            "$ecardRoot$STANDARD_SERVICE_SUFFIX?targetUrl=$ecardRoot$STANDARD_TARGET_SUFFIX"
        }
        val card = cardUrl.trim().ifEmpty { "$ecardRoot$STANDARD_CARD_SUFFIX" }
        val turnover = turnoverUrl.trim().ifEmpty { "$ecardRoot$STANDARD_TURNOVER_SUFFIX" }
        return SchoolProfile(
            id = id.trim(),
            displayName = displayName.trim(),
            casBaseUrl = casRoot,
            casLoginPath = normLoginPath,
            loginFormId = loginFormId.trim().ifEmpty { "pwdFromId" },
            ecardBaseUrl = ecardRoot,
            ecardServiceUrl = service,
            cardUrl = card,
            turnoverUrl = turnover,
            synAccessSource = synAccessSource?.trim()?.ifEmpty { null },
            timeZoneId = timeZoneId.trim().ifEmpty { "Asia/Shanghai" },
            notes = notes,
            verified = verified,
            custom = custom,
        )
    }

    /** 中南大学（新中新一卡通 + 金智 CAS）—— 已实测：登录、卡信息、流水、字段含义 */
    val CSU = fromStandardTemplate(
        id = "csu",
        displayName = "中南大学",
        casBaseUrl = "https://ca.csu.edu.cn",
        ecardBaseUrl = "https://ecard.csu.edu.cn",
        casLoginPath = "/authserver/login",
        loginFormId = "pwdFromId",
        notes = "已实测：tranamt/cardBalance 单位是分；typeId=1 消费(支出)、typeId=2 充值(收入)；" +
            "cllt 必须取 pwdFromId 表单里的 userNameLogin；POST 必须带 service 参数。",
        verified = true,
        custom = false,
    )

    val WHU = fromStandardTemplate(
        id = "whu",
        displayName = "武汉大学",
        casBaseUrl = "https://cas.whu.edu.cn",
        ecardBaseUrl = "https://ecard.whu.edu.cn",
        casLoginPath = "/authserver/login",
        notes = "金智 authserver + 新中新标准模板（未实测，建议先测试连接或使用网页登录）",
    )

    val NJU = fromStandardTemplate(
        id = "nju",
        displayName = "南京大学",
        casBaseUrl = "https://authserver.nju.edu.cn",
        ecardBaseUrl = "https://ecard.nju.edu.cn",
        casLoginPath = "/authserver/login",
        notes = "金智 authserver + 新中新标准模板（未实测，建议先测试连接或使用网页登录）",
    )

    val XMU = fromStandardTemplate(
        id = "xmu",
        displayName = "厦门大学",
        casBaseUrl = "https://ids.xmu.edu.cn",
        ecardBaseUrl = "https://ecard.xmu.edu.cn",
        casLoginPath = "/authserver/login",
        notes = "金智 authserver + 新中新标准模板（未实测，建议先测试连接或使用网页登录）",
    )

    val HNU = fromStandardTemplate(
        id = "hnu",
        displayName = "湖南大学",
        casBaseUrl = "https://cas.hnu.edu.cn",
        ecardBaseUrl = "https://ecard.hnu.edu.cn",
        casLoginPath = "/cas/login",
        notes = "CAS + 新中新标准模板（未实测，建议先测试连接或使用网页登录）",
    )

    val AHU = fromStandardTemplate(
        id = "ahu",
        displayName = "安徽大学",
        casBaseUrl = "https://one.ahu.edu.cn",
        ecardBaseUrl = "https://ycard.ahu.edu.cn",
        casLoginPath = "/cas/login",
        notes = "CAS + 新中新（ycard）标准模板（未实测，建议先测试连接或使用网页登录）",
    )

    val HFUT = fromStandardTemplate(
        id = "hfut",
        displayName = "合肥工业大学",
        casBaseUrl = "https://cas.hfut.edu.cn",
        ecardBaseUrl = "https://ecard.hfut.edu.cn",
        casLoginPath = "/cas/login",
        notes = "CAS + 新中新标准模板（未实测，建议先测试连接或使用网页登录）",
    )

    /** 内置高校列表：中南大学（已实测）+ 同型高校标准模板 */
    val all: List<SchoolProfile> = listOf(CSU, WHU, NJU, XMU, HNU, AHU, HFUT)

    /** 已实测通过的高校子集 */
    val verifiedSchools: List<SchoolProfile>
        get() = all.filter { it.verified }

    /** 接受 null 是为了让「meta 里还没存学校」这种正常情况不必到处写 ?. 或 orEmpty() */
    fun byId(id: String?): SchoolProfile? = all.firstOrNull { it.id == id }

    /** 按 id 解析院校：优先匹配用户自定义院校，再匹配内置列表 */
    fun resolve(id: String?, customSchools: List<SchoolProfile> = emptyList()): SchoolProfile? {
        if (id.isNullOrBlank()) return null
        return customSchools.firstOrNull { it.id == id } ?: byId(id)
    }

    /** 合并展示列表：内置院校（中南在前）+ 用户自定义院校 */
    fun combined(customSchools: List<SchoolProfile>): List<SchoolProfile> {
        if (customSchools.isEmpty()) return all
        val customIds = customSchools.map { it.id }.toSet()
        return all.filterNot { it.id in customIds } + customSchools
    }

    /** 默认学校 */
    val default: SchoolProfile get() = CSU

    /**
     * 用户自己填的学校配置（未验证）。用于「接入其他学校」时先跑一遍看能不能通，
     * 通了再考虑固化进 [all]。
     */
    fun custom(
        id: String,
        displayName: String,
        casBaseUrl: String,
        ecardBaseUrl: String,
        ecardServiceUrl: String = "",
        cardUrl: String = "",
        turnoverUrl: String = "",
        loginFormId: String = "pwdFromId",
        casLoginPath: String = "/authserver/login",
        synAccessSource: String? = "pc",
        timeZoneId: String = "Asia/Shanghai",
        notes: String = "用户自定义，未验证",
    ): SchoolProfile = fromStandardTemplate(
        id = id,
        displayName = displayName,
        casBaseUrl = casBaseUrl,
        ecardBaseUrl = ecardBaseUrl,
        casLoginPath = casLoginPath,
        loginFormId = loginFormId,
        ecardServiceUrl = ecardServiceUrl,
        cardUrl = cardUrl,
        turnoverUrl = turnoverUrl,
        synAccessSource = synAccessSource,
        timeZoneId = timeZoneId,
        notes = notes,
        verified = false,
        custom = true,
    )

    /**
     * 接入一所新学校时要填写/确认的清单。
     * 直接显示在 App 的「添加自定义高校」帮助提示里。
     */
    val ADAPTATION_CHECKLIST: List<String> = listOf(
        "1. 统一身份认证地址（常见如 https://ca.学校域名 或 https://authserver.学校域名）",
        "2. 一卡通站点地址（常见如 https://ecard.学校域名 或 https://ycard.学校域名）",
        "3. 大多数「金智 CAS + 新中新」高校填完上面两个域名即可直接套用标准模板",
        "4. 若「测试连接」提示找不到登录表单，可先改用网页登录，或展开高级参数微调登录路径与接口地址",
    )
}

/**
 * 自定义院校配置的 JSON 编解码器。
 * 用于本地持久化，以及校友之间复制一段配置文本一键导入分享。
 */
object SchoolProfileCodec {

    fun encodeList(schools: List<SchoolProfile>): String {
        val arr = JSONArray()
        schools.forEach { arr.put(toJson(it)) }
        return arr.toString()
    }

    fun decodeList(raw: String?): List<SchoolProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    fromJson(obj)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeSingle(profile: SchoolProfile): String = toJson(profile).toString(2)

    fun decodeSingle(raw: String?): SchoolProfile? {
        if (raw.isNullOrBlank()) return null
        return runCatching { fromJson(JSONObject(raw.trim())) }.getOrNull()
    }

    private fun toJson(p: SchoolProfile): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("displayName", p.displayName)
        put("casBaseUrl", p.casBaseUrl)
        put("casLoginPath", p.casLoginPath)
        put("loginFormId", p.loginFormId)
        put("ecardBaseUrl", p.ecardBaseUrl)
        put("ecardServiceUrl", p.ecardServiceUrl)
        put("cardUrl", p.cardUrl)
        put("turnoverUrl", p.turnoverUrl)
        put("synAccessSource", p.synAccessSource ?: "")
        put("timeZoneId", p.timeZoneId)
        put("notes", p.notes)
    }

    private fun fromJson(o: JSONObject): SchoolProfile? {
        val name = o.optString("displayName").trim()
        val casBase = SchoolRegistry.normalizeBaseUrl(o.optString("casBaseUrl"))
        val ecardBase = SchoolRegistry.normalizeBaseUrl(o.optString("ecardBaseUrl"))
        if (name.isEmpty() || casBase.isEmpty() || ecardBase.isEmpty()) return null
        val rawId = o.optString("id").trim()
            .replace(Regex("[^a-zA-Z0-9_-]"), "")
            .lowercase()
        val id = when {
            rawId.isEmpty() -> "custom-${(name + ecardBase).hashCode().toUInt().toString(16)}"
            SchoolRegistry.byId(rawId) != null -> "custom-$rawId"
            else -> rawId
        }
        return SchoolRegistry.custom(
            id = id,
            displayName = name,
            casBaseUrl = casBase,
            ecardBaseUrl = ecardBase,
            casLoginPath = o.optString("casLoginPath").ifBlank { "/authserver/login" },
            loginFormId = o.optString("loginFormId").ifBlank { "pwdFromId" },
            ecardServiceUrl = o.optString("ecardServiceUrl"),
            cardUrl = o.optString("cardUrl"),
            turnoverUrl = o.optString("turnoverUrl"),
            synAccessSource = o.optString("synAccessSource").ifBlank { null },
            timeZoneId = o.optString("timeZoneId").ifBlank { "Asia/Shanghai" },
            notes = o.optString("notes").ifBlank { "用户自定义配置" },
        )
    }
}
