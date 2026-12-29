package com.morchid.ecardledger.data

import android.content.Context
import com.morchid.ecardledger.accessibility.AccessibilityState
import com.morchid.ecardledger.accessibility.PaymentPageKind
import com.morchid.ecardledger.data.school.CampusCardProvider
import com.morchid.ecardledger.data.school.CampusCardProviders
import com.morchid.ecardledger.data.school.SchoolProfile
import com.morchid.ecardledger.data.school.SchoolProfileCodec
import com.morchid.ecardledger.data.school.SchoolRegistry
import com.morchid.ecardledger.data.school.SchoolTime
import com.morchid.ecardledger.notification.PaymentNotificationParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 根据真实流水自动归类。
 * toAccount 是服务端最稳定的商户分组键（实测）：
 *   1000085 → 洗浴，3200010/3200015/3200002/3200003 → 餐饮，0 → 充值
 * 但学校可能调整，所以关键词匹配优先于账号匹配。
 */
object AutoCategory {

    /**
     * 分类树：一级 → 二级（空表示不再细分）。
     *
     * 二级分类以 `"一级/二级"` 的形式存进 `entries.category` —— **不动表结构**，
     * 统计时按一级聚合，需要时再看二级；用户自定义的分类通过 [mergedTree] 动态合入。
     */
    val TREE: Map<String, List<String>> = linkedMapOf(
        "餐饮" to listOf("食堂", "外卖", "正餐聚餐", "饮品", "零食水果", "烘焙夜宵", "其他餐饮"),
        "购物" to listOf("衣物", "日用品", "数码", "美妆", "寝室家居", "网购百货", "其他购物"),
        "交通" to listOf("公交地铁", "火车", "打车", "单车", "机票", "停车加油", "其他交通"),
        "生活" to listOf("话费网费", "水电宿费", "洗衣理发", "快递寄件", "会员订阅", "其他生活"),
        "洗浴" to listOf("宿舍洗浴", "热水饮水", "洗衣烘干"),
        "学习" to listOf("图书", "打印", "文具耗材", "课程资料", "考试报名", "软件工具", "其他学习"),
        "娱乐" to listOf("游戏", "电影演出", "影音会员", "运动健身", "旅游出行", "潮玩谷子", "其他娱乐"),
        "医疗" to listOf("买药", "门诊挂号", "体检", "医疗护理", "其他医疗"),
        "人情" to listOf("发红包", "请客送礼", "恋爱社交", "AA分摊", "其他人情"),
        "充值" to listOf("校园卡充值", "话费充值", "账户充值", "其他充值"),
        "收入" to listOf("生活费", "工资兼职", "奖助学金", "收红包", "退款报销", "闲置二手", "其他收入"),
        "其他" to emptyList(),
    )

    val DEFAULT_CATEGORIES: List<String> = TREE.keys.toList()

    /** 一级分类名（去掉二级） */
    fun topLevel(category: String): String = category.substringBefore('/')

    /** 二级分类名；没有二级就返回空串 */
    fun subLevel(category: String): String = category.substringAfter('/', "")

    /** 某个一级分类下的内置二级选项 */
    fun subsOf(top: String): List<String> = TREE[top].orEmpty()

    /** 清洗单个分类片段（去斜杠/换行/首尾空白，限长 12 字） */
    fun normalizePart(raw: String): String = raw
        .trim()
        .replace("/", "")
        .replace("\\", "")
        .replace("\n", "")
        .replace("\r", "")
        .replace("\u0001", "")
        .trim()
        .take(12)

    /** 规范化用户输入的自定义分类（支持 `"一级"` 或 `"一级/二级"`） */
    fun normalizeCustom(topRaw: String, subRaw: String = ""): String {
        val top = normalizePart(topRaw)
        if (top.isEmpty()) return ""
        val sub = normalizePart(subRaw)
        return if (sub.isEmpty()) top else "$top/$sub"
    }

    /** 把内置分类树与用户自定义分类合并，保持「其他」始终排在最后 */
    fun mergedTree(customCategories: Collection<String>): Map<String, List<String>> {
        if (customCategories.isEmpty()) return TREE
        val map = LinkedHashMap<String, MutableList<String>>()
        TREE.forEach { (k, v) -> if (k != "其他") map[k] = v.toMutableList() }
        val otherSubs = TREE["其他"].orEmpty().toMutableList()

        customCategories.forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEach
            val top = normalizePart(topLevel(trimmed))
            val sub = normalizePart(subLevel(trimmed))
            if (top.isEmpty()) return@forEach
            if (top == "其他") {
                if (sub.isNotEmpty() && sub !in otherSubs) otherSubs += sub
            } else {
                val list = map.getOrPut(top) { mutableListOf() }
                if (sub.isNotEmpty() && sub !in list) list += sub
            }
        }
        map["其他"] = otherSubs
        return map
    }

    /**
     * 关键词规则。**顺序有意义**：越具体的越靠前。
     *
     * 真机反馈补充的两条：
     *  - 账单里出现「商户」这种泛称 → 归到**购物**（再按商品名细分到衣物/日用品…）
     *  - 「广铁 / 中铁」这类铁路字样 → 归到**交通**（细分到火车）
     */
    private val keywordRules: List<Pair<String, List<String>>> = listOf(
        // 充值先判：「微信支付转账」这种会和其他规则撞
        "充值" to listOf("充值", "微信支付转账", "补助", "退款"),

        // 常见收入项
        "收入/奖助学金" to listOf("奖学金", "助学金", "国奖", "励志奖"),
        "收入/工资兼职" to listOf("工资", "薪资", "兼职", "劳务费", "稿费", "家教"),
        "收入/生活费" to listOf("生活费", "零花钱"),

        // 交通细分
        "交通/火车" to listOf("广铁", "中铁", "铁路", "12306", "列车", "高铁", "火车", "动车"),
        "交通/机票" to listOf("航空", "机票", "航旅", "南航", "国航", "东航", "海航", "机场"),
        "交通/打车" to listOf("滴滴", "出租车", "网约车", "T3出行", "曹操出行", "花小猪", "高德打车", "享道出行"),
        "交通/单车" to listOf("哈啰", "青桔", "共享单车", "美团单车"),
        "交通/公交地铁" to listOf("地铁", "公交", "校车", "轨道交通", "巴士", "乘车码", "一卡通"),
        "交通/停车加油" to listOf("停车", "加油", "中石化", "中石油", "高速", "过路费", "ETC"),
        "交通" to listOf("交通", "车费"),

        // 校园洗浴（保持归到「洗浴」兼容历史数据与单测）
        "洗浴" to listOf("洗浴", "浴室", "热水", "开水"),

        // 生活服务细分
        "生活/话费网费" to listOf("中国移动", "中国联通", "中国电信", "话费", "流量包", "宽带", "校园网", "网费"),
        "生活/水电宿费" to listOf("电费", "水费", "燃气", "物业", "宿舍费", "住宿费", "空调费"),
        "生活/快递寄件" to listOf("顺丰", "菜鸟", "中通", "圆通", "申通", "韵达", "极兔", "邮政", "EMS", "丰巢", "快递"),
        "生活/洗衣理发" to listOf("理发", "美发", "剪发", "造型", "干洗", "洗衣", "海尔洗衣", "企鹅洗衣", "U净"),

        // 购物细分（在泛称之前判）
        "购物/衣物" to listOf("服饰", "服装", "衣", "鞋", "裤", "帽", "优衣库", "耐克", "阿迪", "李宁", "安踏", "波司登"),
        "购物/日用品" to listOf("日用", "洗护", "纸巾", "清洁", "牙膏", "沐浴", "超市", "便利店", "罗森", "全家", "7-ELEVEn", "美宜佳", "屈臣氏"),
        "购物/数码" to listOf("数码", "手机", "电脑", "耳机", "键盘", "显示器", "Apple", "苹果", "小米之家", "华为"),
        "购物/美妆" to listOf("美妆", "化妆", "护肤", "面膜", "口红", "防晒", "丝芙兰"),
        "购物/寝室家居" to listOf("宜家", "名创优品", "MUJI", "无印良品", "家居", "床上用品", "台灯", "收纳"),
        // 「商户」这种泛称：账单里很常见，按购物处理
        "购物" to listOf(
            "商户", "商城", "旗舰店", "专卖店", "淘宝", "天猫", "京东", "拼多多",
            "商店", "购物", "百货", "门店", "得物", "小红书",
        ),

        // 餐饮细分
        "餐饮/食堂" to listOf("食堂", "档口", "白案", "红案", "教工餐"),
        "餐饮/外卖" to listOf("美团外卖", "饿了么", "京东外卖", "外卖", "点餐"),
        "餐饮/饮品" to listOf(
            "奶茶", "咖啡", "星巴克", "瑞幸", "库迪", "蜜雪冰城", "霸王茶姬",
            "茶百道", "古茗", "喜茶", "奈雪", "沪上阿姨", "书亦", "一点点", "CoCo", "饮品", "果汁", "茶",
        ),
        "餐饮/零食水果" to listOf("水果", "零食", "百果园", "零食很忙", "赵一鸣", "好想来", "良品铺子", "绝味", "周黑鸭"),
        "餐饮/烘焙夜宵" to listOf("面包", "蛋糕", "烘焙", "好利来", "鲍师傅", "烧烤", "夜宵", "炸鸡", "肯德基", "麦当劳", "华莱士", "塔斯汀", "必胜客", "汉堡"),
        "餐饮/正餐聚餐" to listOf("火锅", "海底捞", "烤肉", "日料", "自助餐", "酒楼", "饭店", "餐馆", "料理", "湘菜", "川菜", "面馆", "粉店", "米粉", "麻辣烫", "黄焖鸡", "沙县"),
        "餐饮" to listOf("餐厅", "小吃", "餐", "米饭", "面食", "饮"),

        // 学习细分
        "学习/打印" to listOf("打印", "复印", "文印", "装订"),
        "学习/图书" to listOf("图书", "书店", "当当", "孔夫子", "教材", "阅览"),
        "学习/文具耗材" to listOf("文具", "晨光", "得力", "笔记本", "签字笔", "钢笔"),
        "学习/考试报名" to listOf("四六级", "考研", "考公", "雅思", "托福", "报名费", "考试"),
        "学习/课程资料" to listOf("网课", "课程", "知乎", "得到", "慕课", "学堂"),
        "学习/软件工具" to listOf("iCloud", "百度网盘", "WPS", "Notion", "ChatGPT", "Claude", "GitHub", "云盘"),

        // 医疗细分
        "医疗/买药" to listOf("药房", "药店", "大药房", "益丰", "老百姓", "叮当快药", "买药", "药品", "药"),
        "医疗/体检" to listOf("体检", "爱康", "美年"),
        "医疗/门诊挂号" to listOf("医院", "医务", "门诊", "挂号", "诊所", "口腔", "牙科", "眼科"),

        // 娱乐细分
        "娱乐/游戏" to listOf("游戏", "Steam", "米哈游", "鹰角", "明日方舟", "原神", "王者荣耀", "和平精英", "Nintendo", "PlayStation"),
        "娱乐/电影演出" to listOf("电影", "影城", "影院", "猫眼", "淘票票", "大麦", "演出", "演唱会", "音乐节", "展览", "门票"),
        "娱乐/影音会员" to listOf("爱奇艺", "腾讯视频", "优酷", "芒果TV", "哔哩哔哩", "网易云音乐", "QQ音乐", "酷狗", "Spotify", "会员"),
        "娱乐/运动健身" to listOf("健身", "游泳", "羽毛球", "篮球", "乒乓球", "台球", "球馆", "体育"),
        "娱乐/旅游出行" to listOf("酒店", "民宿", "宾馆", "携程", "去哪儿", "飞猪", "同程", "景区", "公园"),
        "娱乐" to listOf("KTV", "剧本杀", "密室", "桌游"),

        // 人情细分
        "人情/发红包" to listOf("微信红包", "支付宝红包", "红包"),
    )

    private val accountRules = mapOf(
        "1000085" to "洗浴",
        // 账号维度只知道"这是餐饮消费"，不该假装知道是食堂 —— 所以这里停在一级
        "3200010" to "餐饮",
        "3200015" to "餐饮",
        "3200002" to "餐饮",
        "3200003" to "餐饮",
    )

    fun guess(merchant: String, kind: String, payName: String, toAccount: String): String {
        if (kind.contains("充值") || payName.contains("转账")) return "充值"
        val haystack = "$merchant $payName"
        for ((category, keywords) in keywordRules) {
            if (keywords.any { haystack.contains(it) }) return category
        }
        accountRules[toAccount]?.let { return it }
        return "其他"
    }
}

data class SyncOutcome(
    val inserted: Int,
    val total: Int,
    val card: CardInfo? = null,
    val message: String? = null,
    /**
     * 被频率限制拦住时的说明。
     * **非 null 表示这次根本没发任何请求**（不是请求失败，而是压根没发），
     * 这是防止触发学校风控的关键。
     */
    val throttled: String? = null,
) {
    companion object {
        fun blocked(reason: String, card: CardInfo?): SyncOutcome =
            SyncOutcome(inserted = 0, total = 0, card = card, message = null, throttled = reason)
    }
}

class LedgerRepository(context: Context) {

    private val appContext = context.applicationContext
    private val db = LedgerDb.shared(appContext)
    private val http = HttpClient()
    private val credentials = CredentialStore(appContext)
    private val throttle = SyncThrottle(db)

    @Volatile
    private var token: String? = null
    @Volatile
    private var cachedCard: CardInfo? = null

    // ---------------------------------------------------------------- 学校

    data class CardStatusSummary(
        val cardName: String = "",
        val frozen: Boolean = false,
        val lost: Boolean = false,
        val pendingBalanceCents: Long = 0L,
    )

    /** 当前接入的学校；存在 meta 里，换学校不用重装 App */
    var schoolId: String
        get() = db.getMeta(KEY_SCHOOL_ID) ?: SchoolRegistry.default.id
        set(value) {
            db.putMeta(KEY_SCHOOL_ID, value)
            // 换学校后旧 token 失效
            token = null
            cachedCard = null
        }

    fun customSchools(): List<SchoolProfile> =
        SchoolProfileCodec.decodeList(db.getMeta(KEY_CUSTOM_SCHOOLS))

    fun allSchools(): List<SchoolProfile> = SchoolRegistry.combined(customSchools())

    fun schoolProfile(): SchoolProfile =
        SchoolRegistry.resolve(schoolId, customSchools()) ?: SchoolRegistry.default

    fun saveCustomSchool(profile: SchoolProfile): SchoolProfile {
        val normalized = SchoolRegistry.custom(
            id = profile.id.ifBlank {
                "custom-${(profile.displayName + profile.ecardBaseUrl).hashCode().toUInt().toString(16)}"
            },
            displayName = profile.displayName,
            casBaseUrl = profile.casBaseUrl,
            ecardBaseUrl = profile.ecardBaseUrl,
            ecardServiceUrl = profile.ecardServiceUrl,
            cardUrl = profile.cardUrl,
            turnoverUrl = profile.turnoverUrl,
            loginFormId = profile.loginFormId,
            casLoginPath = profile.casLoginPath,
            synAccessSource = profile.synAccessSource,
            timeZoneId = profile.timeZoneId,
            notes = profile.notes.ifBlank { "用户自定义配置" },
        )
        val current = customSchools().filterNot { it.id == normalized.id }.toMutableList()
        current += normalized
        db.putMeta(KEY_CUSTOM_SCHOOLS, SchoolProfileCodec.encodeList(current.takeLast(MAX_CUSTOM_SCHOOLS)))
        return normalized
    }

    fun deleteCustomSchool(id: String): Boolean {
        val current = customSchools()
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        db.putMeta(KEY_CUSTOM_SCHOOLS, SchoolProfileCodec.encodeList(next))
        if (schoolId == id) {
            schoolId = SchoolRegistry.default.id
        }
        return true
    }

    suspend fun probeSchool(profile: SchoolProfile): SchoolProbeResult =
        withContext(Dispatchers.IO) {
            EcardApi.probeSchool(http, profile)
        }

    fun lastCardStatus(): CardStatusSummary {
        cachedCard?.let { c ->
            return CardStatusSummary(
                cardName = c.cardName,
                frozen = c.frozen,
                lost = c.lost,
                pendingBalanceCents = c.pendingBalanceCents,
            )
        }
        val raw = db.getMeta(KEY_CARD_STATUS).orEmpty()
        if (raw.isBlank()) return CardStatusSummary()
        val parts = raw.split(LOG_SEPARATOR)
        return CardStatusSummary(
            cardName = parts.getOrNull(0).orEmpty(),
            frozen = parts.getOrNull(1) == "1",
            lost = parts.getOrNull(2) == "1",
            pendingBalanceCents = parts.getOrNull(3)?.toLongOrNull() ?: 0L,
        )
    }

    private fun saveCardStatus(card: CardInfo) {
        val encoded = listOf(
            card.cardName.replace('\n', ' '),
            if (card.frozen) "1" else "0",
            if (card.lost) "1" else "0",
            card.pendingBalanceCents.toString(),
        ).joinToString(LOG_SEPARATOR)
        db.putMeta(KEY_CARD_STATUS, encoded)
    }

    /** 校园卡数据源：上层不关心是哪家厂商，只认这个接口 */
    private fun provider(): CampusCardProvider = CampusCardProviders.byProfile(schoolProfile())

    // ---------------------------------------------------------------- 凭据

    fun savedCredentials(): Pair<String, String>? = credentials.load()

    /**
     * 是否有可用的校园卡凭据。
     *
     * 两条来源：存下来的账号密码，或者网页登录拿到的 token。
     * 网页登录这条路**没有密码可存**，所以同步入口不能只认 [savedCredentials] ——
     * 否则用户明明刚登录成功，点同步却被告知"凭据没保存，请重新登录"。
     */
    fun hasCampusCredential(): Boolean =
        credentials.hasCredentials() ||
            !token.isNullOrBlank() ||
            credentials.hasWebSession() ||
            !db.getMeta(KEY_WEB_TOKEN).isNullOrBlank()

    /**
     * 启动时恢复网页登录的凭据。
     *
     * 优先从 Android Keystore 加密存储中读出 token / cookie / User-Agent；
     * 若老版本曾明文写在 SQLite meta 表里，读出后迁移到加密存储并擦除明文。
     */
    fun restoreWebCredential() {
        if (!token.isNullOrBlank()) return
        val encrypted = credentials.loadWebSession()
        if (encrypted != null) {
            token = encrypted.token
            if (encrypted.userAgent.isNotBlank()) {
                WebSessionBridge.userAgent = encrypted.userAgent
            }
            if (encrypted.cookieHeader.isNotBlank()) {
                WebSessionBridge.cookieHeader = encrypted.cookieHeader
                runCatching { adoptWebCookies() }
            }
            return
        }

        // 兼容老版本：从旧 meta 明文迁入 Keystore 加密存储
        val legacyToken = db.getMeta(KEY_WEB_TOKEN)?.trim().orEmpty()
        if (legacyToken.isEmpty()) return
        val legacyCookie = db.getMeta(KEY_WEB_COOKIE)?.trim().orEmpty()
        val legacyUa = db.getMeta(KEY_WEB_UA)?.trim().orEmpty()
        token = legacyToken
        if (legacyUa.isNotEmpty()) WebSessionBridge.userAgent = legacyUa
        if (legacyCookie.isNotEmpty()) {
            WebSessionBridge.cookieHeader = legacyCookie
            runCatching { adoptWebCookies() }
        }
        if (credentials.saveWebSession(CredentialStore.WebSession(legacyToken, legacyCookie, legacyUa))) {
            clearLegacyPlaintextWebMeta()
        }
    }

    /** 退出或 token 过期时清掉持久化的网页凭据 */
    private fun clearWebCredential() {
        credentials.clearWebSession()
        clearLegacyPlaintextWebMeta()
        WebSessionBridge.cookieHeader = null
    }

    private fun clearLegacyPlaintextWebMeta() {
        db.putMeta(KEY_WEB_TOKEN, "")
        db.putMeta(KEY_WEB_COOKIE, "")
        db.putMeta(KEY_WEB_UA, "")
    }

    /** @return 是否成功加密保存；Keystore 不可用时返回 false，不抛异常 */
    fun saveCredentials(username: String, password: String): Boolean =
        credentials.save(username, password)
    fun clearCredentials() {
        clearWebCredential()
        credentials.clear()
        // 同时丢掉 CAS 会话 cookie：否则「退出」后再次登录会复用旧会话、根本不校验密码。
        // 退出就该是真的退出。
        http.clearCookies()
        token = null
        cachedCard = null
        db.putMeta(KEY_CARD_STATUS, "")
    }

    /**
     * 把 WebView 抓到的会话 cookie 注入 App 的 cookie 仓库。
     *
     * 注意：android.webkit.CookieManager.getCookie() 返回的是请求头格式（`k1=v1; k2=v2`），
     * 不能直接传给 java.net.HttpCookie.parse() —— 后者只认单条 Set-Cookie，
     * 会把第一个分号后面的其他 cookie 当属性全部丢弃。必须按 `;` 逐条拆分写入。
     */
    private fun adoptWebCookies() {
        val header = WebSessionBridge.cookieHeader ?: return
        if (header.isBlank()) return
        val jar = (java.net.CookieHandler.getDefault() as? java.net.CookieManager)?.cookieStore ?: return
        val base = runCatching { java.net.URI(casBaseForCookies()) }.getOrNull() ?: return
        val host = base.host
        parseCookiePairs(header).forEach { (name, value) ->
            runCatching {
                val cookie = java.net.HttpCookie(name, value).apply {
                    domain = host
                    path = "/"
                    version = 0
                }
                jar.add(base, cookie)
            }
        }
    }

    /** cookie 必须挂在学校域名下，随便挂个 host 服务器不会带过来 */
    private fun casBaseForCookies(): String = schoolProfile().ecardBaseUrl

    fun lastSyncText(): String? = db.getMeta(KEY_LAST_SYNC)

    /** 上次同步时间的毫秒值；从未同步过或时间串解析不了时返回 null */
    fun lastSyncMillis(): Long? {
        val text = db.getMeta(KEY_LAST_SYNC) ?: return null
        return runCatching {
            SimpleDateFormat(SYNC_STAMP_PATTERN, Locale.CHINA).parse(text)?.time
        }.getOrNull()
    }

    fun updateCategory(
        orderId: String,
        category: String,
        applyToHistory: Boolean = false,
    ): Int {
        val existing = db.byOrderId(orderId)
        db.updateCategory(orderId, category)
        val merchant = existing?.merchant?.trim().orEmpty()
        if (merchant.isNotEmpty() && !isGenericMerchant(merchant)) {
            learnMerchantCategory(merchant, category)
            if (applyToHistory) {
                return db.bulkUpdateCategoryByMerchant(merchant, category)
            }
        }
        return 1
    }

    fun updateNote(orderId: String, note: String) = db.updateNote(orderId, note)

    fun updateTags(orderId: String, tags: List<String>) {
        db.updateTags(orderId, EntryTags.encode(tags))
    }

    // ---------------------------------------------------------------- 自定义分类与标签

    fun customCategories(): List<String> =
        db.getMeta(KEY_CUSTOM_CATEGORIES)
            ?.split('\n')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            .orEmpty()

    /** 新增自定义分类（可传一级分类，或一级 + 二级分类）；已存在或无效返回 false */
    fun addCustomCategory(topCategory: String, subCategory: String = ""): Boolean {
        val full = AutoCategory.normalizeCustom(topCategory, subCategory)
        if (full.isEmpty()) return false
        val top = AutoCategory.topLevel(full)
        val sub = AutoCategory.subLevel(full)
        // 已是内置分类则不再重复写入自定义列表
        if (sub.isEmpty() && top in AutoCategory.TREE) return false
        if (sub.isNotEmpty() && sub in AutoCategory.TREE[top].orEmpty()) return false
        val current = customCategories().toMutableList()
        if (full in current) return false
        current += full
        db.putMeta(KEY_CUSTOM_CATEGORIES, current.takeLast(MAX_CUSTOM_CATEGORIES).joinToString("\n"))
        return true
    }

    fun removeCustomCategory(fullCategory: String): Boolean {
        val target = fullCategory.trim()
        val current = customCategories().toMutableList()
        val removed = current.remove(target)
        if (removed) {
            db.putMeta(KEY_CUSTOM_CATEGORIES, current.joinToString("\n"))
        }
        return removed
    }

    /** 用户标签库（首次未编辑过时返回内置常用预设；用户可任意增删） */
    fun userTags(): List<String> {
        val raw = db.getMeta(KEY_USER_TAGS) ?: return EntryTags.DEFAULT_TAGS
        if (raw.isBlank()) return emptyList()
        return raw.split('\n')
            .map { EntryTags.normalize(it) }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun addUserTag(rawTag: String): Boolean {
        val clean = EntryTags.normalize(rawTag)
        if (clean.isEmpty()) return false
        val current = userTags().toMutableList()
        if (clean in current) return false
        current += clean
        db.putMeta(KEY_USER_TAGS, current.takeLast(MAX_USER_TAGS).joinToString("\n"))
        return true
    }

    fun removeUserTag(tag: String): Boolean {
        val clean = EntryTags.normalize(tag)
        val current = userTags().toMutableList()
        val removed = current.remove(clean)
        if (removed) {
            db.putMeta(KEY_USER_TAGS, current.joinToString("\n"))
        }
        return removed
    }

    /** 改一笔记录的名称（交易对方/商户）；记住别名规则，并可选同步更新历史同名流水 */
    fun updateMerchant(
        orderId: String,
        merchant: String,
        applyToHistory: Boolean = false,
    ): Int {
        val clean = merchant.trim()
        if (clean.isEmpty()) return 0
        val existing = db.byOrderId(orderId)
        val oldMerchant = existing?.merchant?.trim().orEmpty()
        if (oldMerchant.isNotEmpty() && oldMerchant != clean && !isGenericMerchant(oldMerchant)) {
            learnMerchantAlias(oldMerchant, clean)
            if (applyToHistory) {
                return db.bulkRenameMerchant(oldMerchant, clean).coerceAtLeast(1)
            }
        }
        db.updateMerchant(orderId, clean)
        return 1
    }

    /**
     * 全字段编辑单条账目（金额、方向、商户、分类、备注、归属账户、时间）。
     * 自动学习商户分类与别名；若勾选 [applyToHistory]，同步更新历史同名流水。
     */
    fun updateEntry(
        orderId: String,
        amountCents: Long,
        isIncome: Boolean,
        merchant: String,
        category: String,
        note: String,
        accountId: String,
        epochMillis: Long,
        applyToHistory: Boolean = false,
        tags: List<String>? = null,
    ): Int {
        val existing = db.byOrderId(orderId) ?: return 0
        val cleanMerchant = merchant.trim().ifBlank { existing.merchant }
        val cleanCategory = category.trim().ifBlank { "其他" }
        val cleanNote = note.trim()
        val targetAccount = accountId.ifBlank { existing.accountId }
        val kind = when {
            existing.kind == KIND_NEEDS_REVIEW -> if (isIncome) "收入" else "支出"
            existing.isIncome != isIncome -> if (isIncome) "收入" else "支出"
            else -> existing.kind.ifBlank { if (isIncome) "收入" else "支出" }
        }
        val timeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .apply { timeZone = SchoolTime.zoneOf(schoolProfile().timeZoneId) }
            .format(Date(epochMillis))

        var affected = 1
        db.inTransaction {
            db.updateEntryFields(
                orderId = orderId,
                amountCents = amountCents,
                isIncome = isIncome,
                kind = kind,
                merchant = cleanMerchant,
                category = cleanCategory,
                note = cleanNote,
                accountId = targetAccount,
                timeText = timeText,
                epochMillis = epochMillis,
                tagsEncoded = tags?.let { EntryTags.encode(it) },
            )
            val oldMerchant = existing.merchant.trim()
            if (oldMerchant.isNotEmpty() && oldMerchant != cleanMerchant && !isGenericMerchant(oldMerchant)) {
                learnMerchantAlias(oldMerchant, cleanMerchant)
                if (applyToHistory) {
                    affected = maxOf(affected, db.bulkRenameMerchant(oldMerchant, cleanMerchant))
                }
            }
            if (cleanMerchant.isNotEmpty() && !isGenericMerchant(cleanMerchant) && cleanCategory != "其他") {
                learnMerchantCategory(cleanMerchant, cleanCategory)
                if (applyToHistory) {
                    affected = maxOf(affected, db.bulkUpdateCategoryByMerchant(cleanMerchant, cleanCategory))
                }
            }
        }
        if (existing.amountCents != amountCents ||
            existing.isIncome != isIncome ||
            existing.accountId != targetAccount
        ) {
            tryPairTransfer(orderId)
        }
        return affected
    }

    // ---------------------------------------------------------------- 本地自学习：商户 → 分类 / 别名

    fun merchantCategoryRules(): Map<String, String> =
        parseRulesMap(db.getMeta(KEY_MERCHANT_CAT_RULES))

    fun merchantAliasRules(): Map<String, String> =
        parseRulesMap(db.getMeta(KEY_MERCHANT_ALIAS_RULES))

    fun learnMerchantCategory(merchant: String, category: String) {
        val key = merchant.trim()
        val value = category.trim()
        if (key.isEmpty() || value.isEmpty() || value == "其他" || isGenericMerchant(key)) return
        val rules = merchantCategoryRules().toMutableMap()
        rules[key] = value
        db.putMeta(KEY_MERCHANT_CAT_RULES, serializeRulesMap(rules))
    }

    fun learnMerchantAlias(rawMerchant: String, alias: String) {
        val key = rawMerchant.trim()
        val value = alias.trim()
        if (key.isEmpty() || value.isEmpty() || key == value || isGenericMerchant(key)) return
        val rules = merchantAliasRules().toMutableMap()
        rules[key] = value
        db.putMeta(KEY_MERCHANT_ALIAS_RULES, serializeRulesMap(rules))
    }

    /** 若用户曾经给该商户起过别名，自动替换为习惯名称 */
    fun applyLearnedMerchant(rawMerchant: String): String {
        val clean = rawMerchant.trim()
        if (clean.isEmpty() || isGenericMerchant(clean)) return clean
        return merchantAliasRules()[clean]?.takeIf { it.isNotBlank() } ?: clean
    }

    /** 优先命中用户自学习分类规则，未命中再回落到 [AutoCategory.guess] */
    fun resolveCategory(
        merchant: String,
        kind: String,
        payName: String,
        toAccount: String,
        rawMerchant: String = "",
    ): String {
        val rules = merchantCategoryRules()
        val clean = merchant.trim()
        rules[clean]?.takeIf { it.isNotBlank() }?.let { return it }
        val cleanRaw = rawMerchant.trim()
        if (cleanRaw.isNotEmpty() && cleanRaw != clean) {
            rules[cleanRaw]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return AutoCategory.guess(merchant, kind, payName, toAccount)
    }

    private fun parseRulesMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        raw.split('\n').forEach { line ->
            val sep = line.indexOf(LOG_SEPARATOR)
            if (sep > 0 && sep < line.lastIndex) {
                val k = line.substring(0, sep).trim()
                val v = line.substring(sep + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    private fun serializeRulesMap(map: Map<String, String>): String =
        map.entries.toList().takeLast(MAX_LEARNED_RULES).joinToString("\n") { (k, v) ->
            "${k.replace('\n', ' ')}$LOG_SEPARATOR${v.replace('\n', ' ')}"
        }

    /**
     * 补全一条「待确认」记录（通知抓到了、但金额没认出来）。
     *
     * 补上金额和收支方向之后它就变成正常账目；因为账户余额是
     * 「快照 + 快照之后的流水」算出来的，**余额会自动跟着更新**，不用另外处理。
     */
    fun confirmEntry(
        orderId: String,
        amountCents: Long,
        isIncome: Boolean,
        category: String,
    ) {
        db.confirmEntry(
            orderId = orderId,
            amountCents = amountCents,
            isIncome = isIncome,
            kind = if (isIncome) "收入" else "支出",
            category = category.ifBlank { "其他" },
        )
        // 金额变了，之前可能配过的内部转账要重新评估
        tryPairTransfer(orderId)
    }

    /**
     * 删除任意一条记录（不再限于手动记的）。
     *
     * 起因是真机反馈：通知误抓了一堆记录，而界面上**只有手动记的才能删**，
     * 用户只能眼看着垃圾堆着。删除会留下墓碑，所以同步/重复通知不会把它插回来。
     */
    fun deleteEntry(orderId: String) = db.delete(orderId)

    /** 撤回删除：移除墓碑并原样写回被删账目 */
    fun restoreDeletedEntry(entry: LedgerEntry): Boolean {
        val restored = db.restoreDeletedEntry(entry)
        if (restored) {
            AccessibilityState.notifyLedgerChanged()
        }
        return restored
    }

    /**
     * 批量删除（待确认的旧消息一次清掉）。
     * 每条都会留墓碑 —— 否则重复通知或者下一次同步会把它们又插回来。
     */
    fun deleteEntries(orderIds: Collection<String>): Int {
        val valid = orderIds.filter { it.isNotBlank() }
        if (valid.isEmpty()) return 0
        return db.inTransaction {
            valid.forEach { db.delete(it) }
            valid.size
        }
    }

    /** 这条记录是否已被删除（墓碑），测试与排查用 */
    fun isEntryDeleted(orderId: String): Boolean = db.isDeleted(orderId)

    fun manualEntries(): List<LedgerEntry> = db.all().filter { it.manual }

    fun allEntries(): List<LedgerEntry> = db.all()

    fun entriesBetween(fromMillis: Long, toMillis: Long): List<LedgerEntry> =
        db.between(fromMillis, toMillis)

    fun count(): Int = db.count()

    /**
     * 数据库连接由 [LedgerDb.shared] 进程级共享，主界面与通知服务共用同一实例，
     * 单个组件销毁时不应关闭共享连接，以免打断另一侧正在进行的读写。
     */
    fun close() = Unit

    // ---------------------------------------------------------------- 数据导出与加密备份/恢复

    /** 导出全量账目为标准 UTF-8 BOM CSV，返回 (CSV 字节, 账目条数) */
    fun exportCsvBytes(): Pair<ByteArray, Int> {
        val entries = db.allUnlimited()
        val accounts = db.accounts()
        return BackupManager.exportCsvBytes(entries, accounts) to entries.size
    }

    /** 打包当前全量账本快照（仅含账户、全量流水、墓碑与非敏感偏好，绝不含密码/Cookie/Token） */
    fun createBackupSnapshot(nowMillis: Long = System.currentTimeMillis()): BackupManager.BackupSnapshot =
        BackupManager.BackupSnapshot(
            exportedAt = nowMillis,
            accounts = db.accounts(),
            entries = db.allUnlimited(),
            deletedOrders = db.allDeletedOrders(),
            preferences = BackupManager.filterSafePreferences(db.allMeta()),
        )

    /** 用用户口令 AES-256-GCM 加密全量备份，返回 (密文字节, 账目条数) */
    fun exportEncryptedBackup(password: String): Pair<ByteArray, Int> {
        val snapshot = createBackupSnapshot()
        return BackupManager.encryptSnapshot(snapshot, password) to snapshot.entries.size
    }

    /**
     * 解密并还原加密备份文件。
     * 全部写入包进单个 SQLite 事务保证原子性；绝不触碰本机登录密码与校园卡凭据。
     */
    fun restoreEncryptedBackup(
        bytes: ByteArray,
        password: String,
        mode: BackupManager.RestoreMode = BackupManager.RestoreMode.MERGE,
    ): BackupManager.RestoreSummary {
        val snapshot = BackupManager.decryptSnapshot(bytes, password)
        var accountsRestored = 0
        var entriesInserted = 0
        var entriesSkipped = 0
        var prefsRestored = 0

        db.inTransaction {
            if (mode == BackupManager.RestoreMode.REPLACE) {
                db.clearLedgerDataForRestore()
                snapshot.accounts.forEach { acc ->
                    db.upsertAccount(acc)
                    accountsRestored++
                }
                snapshot.entries.forEach { entry ->
                    if (db.insert(entry)) entriesInserted++ else entriesSkipped++
                }
                snapshot.deletedOrders.forEach { (oid, ts) ->
                    db.insertDeletedOrder(oid, ts)
                }
                snapshot.preferences.forEach { (k, v) ->
                    db.putMeta(k, v)
                    prefsRestored++
                }
            } else {
                snapshot.accounts.forEach { acc ->
                    if (db.ensureAccount(acc)) accountsRestored++
                }
                snapshot.entries.forEach { entry ->
                    if (db.insert(entry)) entriesInserted++ else entriesSkipped++
                }
                snapshot.deletedOrders.forEach { (oid, ts) ->
                    db.insertDeletedOrder(oid, ts)
                }
                prefsRestored = mergeRestoredPreferences(snapshot.preferences)
            }
        }
        AccessibilityState.notifyLedgerChanged()
        return BackupManager.RestoreSummary(
            mode = mode,
            accountsRestored = accountsRestored,
            entriesInserted = entriesInserted,
            entriesSkipped = entriesSkipped,
            preferencesRestored = prefsRestored,
            exportedAt = snapshot.exportedAt,
        )
    }

    private fun mergeRestoredPreferences(incoming: Map<String, String>): Int {
        var applied = 0
        for ((key, value) in incoming) {
            if (value.isBlank()) continue
            when (key) {
                KEY_CUSTOM_CATEGORIES,
                KEY_USER_TAGS,
                KEY_NOTIF_SENDERS,
                KEY_NOTIF_CHANNELS,
                -> {
                    val cur = db.getMeta(key)?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                    val add = value.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                    val merged = (cur + add).distinct()
                    if (merged.size > cur.size) {
                        db.putMeta(key, merged.joinToString("\n"))
                        applied++
                    }
                }
                KEY_MERCHANT_CAT_RULES,
                KEY_MERCHANT_ALIAS_RULES,
                -> {
                    val curMap = parseRulesMap(db.getMeta(key)).toMutableMap()
                    val addMap = parseRulesMap(value)
                    var changed = false
                    for ((rk, rv) in addMap) {
                        if (rk !in curMap) {
                            curMap[rk] = rv
                            changed = true
                        }
                    }
                    if (changed) {
                        db.putMeta(key, serializeRulesMap(curMap))
                        applied++
                    }
                }
                KEY_CUSTOM_SCHOOLS -> {
                    val cur = customSchools()
                    val curIds = cur.map { it.id }.toSet()
                    val add = SchoolProfileCodec.decodeList(value).filterNot { it.id in curIds }
                    if (add.isNotEmpty()) {
                        db.putMeta(
                            KEY_CUSTOM_SCHOOLS,
                            SchoolProfileCodec.encodeList((cur + add).takeLast(MAX_CUSTOM_SCHOOLS)),
                        )
                        applied++
                    }
                }
                else -> {
                    if (db.getMeta(key).isNullOrBlank()) {
                        db.putMeta(key, value)
                        applied++
                    }
                }
            }
        }
        return applied
    }

    // ---------------------------------------------------------------- 账单导入

    /** 一次导入的结果，直接显示给用户 */
    data class ImportSummary(
        val platformLabel: String,
        val imported: Int,
        /** 与已有的通知/无障碍记录重复（同一笔钱已经抓到了） */
        val duplicateOfNotification: Int,
        /** 这份账单之前导入过（交易单号已存在） */
        val alreadyImported: Int,
        /** 账单把已有的「待确认」记录补全了（红包/转账通知没金额，账单里有） */
        val reconciledPending: Int,
        val skippedRows: Int,
        val warnings: List<String>,
        /** 在已有自动记账记录上回填补全了商户/商品/付款方式详情的条数 */
        val enrichedExisting: Int = 0,
    )

    /**
     * 导入一份账单（微信/支付宝导出的 CSV/XLSX）。
     *
     * 对账分三层，都是为了「不重复、也不漏、详情更全」：
     *  1. **同一份账单重复导入** —— 用交易单号当 orderId，数据库唯一约束直接挡住
     *  2. **补全已有的「待确认」** —— 红包/转账的通知没有金额，账单里有。
     *     把那条待确认直接补全（金额、方向、对方、付款方式都填上），不新增重复条。
     *  3. **自动记账（通知/无障碍）已经抓到的** —— 同账户 + 同方向 + 同金额 + 时间相差 ≤2 小时 →
     *     不插第二条，同时把官方账单里的真实商户、商品说明、付款方式回填升级到原记录上。
     *
     * 这样实时渠道负责秒记，官方账单负责无损补全详情与红包/转账。
     */
    fun importBill(
        records: List<BillImporter.BillRecord>,
        platformLabel: String,
        skippedRows: Int = 0,
        warnings: List<String> = emptyList(),
    ): ImportSummary {
        if (records.isEmpty()) {
            return ImportSummary(platformLabel, 0, 0, 0, 0, skippedRows, warnings)
        }

        // 账单里的时间是北京时间的墙上时间，按学校时区解析（与校园卡流水同一套规则）
        val zone = schoolProfile().timeZoneId
        val normalizedTimes = records.map { normalizeTime(it.timeText) }
        val parsedEpochs = normalizedTimes.map { t ->
            SchoolTime.parseWallClock(t, zone)
                ?: System.currentTimeMillis()
        }
        val minEpoch = (parsedEpochs.minOrNull() ?: 0L) - REFUND_MATCH_WINDOW_MS
        val maxEpoch = (parsedEpochs.maxOrNull() ?: Long.MAX_VALUE) + REFUND_MATCH_WINDOW_MS
        // 只按账单覆盖的时间窗拉自动记账记录（通知 + 无障碍），避免被 all() 的 2000 条上限截断
        val autoEntries = db.autoEntriesBetween(minEpoch, maxEpoch)

        var imported = 0
        var duplicateOfNotification = 0
        var enrichedExisting = 0
        var alreadyImported = 0
        var reconciledPending = 0
        // 这一轮里已经被补全的待确认，以及已经匹配过重复的自动记录，都不允许被第二条账单再匹配一次
        val consumedPending = HashSet<String>()
        val consumedNotifications = HashSet<String>()

        db.inTransaction {
            records.forEachIndexed { idx, record ->
                val channelAccountId = channelAccountIdFor(record.platform) ?: return@forEachIndexed
                val routedAccountId = resolvePaymentAccountId(channelAccountId, record.method)
                // 内部划转（如零钱提现/充值）主记录固定落在渠道账户（微信零钱），银行卡作为对手腿配对入账
                val targetAccountId = if (record.isTransfer) channelAccountId else routedAccountId
                val timeText = normalizedTimes[idx]
                val epoch = parsedEpochs[idx]
                val isIncome = record.direction == BillImporter.Direction.INCOME
                val isRefundRecord = isIncome && (record.kind.contains("退") || record.status.contains("退"))
                val detailNote = formatPaymentNote(
                    paymentMethod = record.method,
                    productName = record.item,
                    extraNote = record.note,
                )

                val rawPeer = record.peer.ifBlank { record.item }
                val learnedPeer = applyLearnedMerchant(rawPeer)
                // 二层：能不能补全一条金额为 0 的「待确认」（红包/转账就是这种），按时间差最近匹配
                val pending = autoEntries
                    .filter { n ->
                        n.kind == KIND_NEEDS_REVIEW &&
                            n.orderId !in consumedPending &&
                            (n.accountId == channelAccountId || n.accountId == targetAccountId) &&
                            n.amountCents == 0L &&
                            kotlin.math.abs(n.epochMillis - epoch) <= NOTIFICATION_MATCH_WINDOW_MS
                    }
                    .minByOrNull { kotlin.math.abs(it.epochMillis - epoch) }
                if (pending != null) {
                    db.confirmEntry(
                        orderId = pending.orderId,
                        amountCents = record.amountCents,
                        isIncome = isIncome,
                        kind = if (isIncome) "收入" else "支出",
                        category = resolveCategory(
                            merchant = learnedPeer.ifBlank { record.peer + record.item },
                            kind = record.kind,
                            payName = record.method,
                            toAccount = "",
                            rawMerchant = rawPeer,
                        ),
                        merchant = learnedPeer.ifBlank { null },
                        note = detailNote,
                        payName = record.method.ifBlank { null },
                        accountId = if (targetAccountId != pending.accountId) targetAccountId else null,
                    )
                    // 账单这条也算处理过了，否则下次导入又会插一条重复的
                    db.markOrderHandled(billOrderId(record))
                    consumedPending += pending.orderId
                    reconciledPending++
                    return@forEachIndexed
                }

                // 三层：和通知/无障碍抓到的同一笔比对（按时间差最近一对一消费；退款通知常见延迟 >2h，放宽至 24h）
                val matchedAuto = autoEntries
                    .filter { n ->
                        if (n.orderId in consumedNotifications || n.orderId in consumedPending) return@filter false
                        if (n.kind == KIND_NEEDS_REVIEW) return@filter false
                        if (n.accountId != channelAccountId && n.accountId != targetAccountId) return@filter false
                        if (n.isIncome != isIncome || n.amountCents != record.amountCents) return@filter false
                        val refundLike = isRefundRecord || (n.isIncome && (n.kind.contains("退") || n.rawText.contains("退") || n.note.contains("退")))
                        val windowMs = if (refundLike) REFUND_MATCH_WINDOW_MS else NOTIFICATION_MATCH_WINDOW_MS
                        kotlin.math.abs(n.epochMillis - epoch) <= windowMs
                    }
                    .minByOrNull { kotlin.math.abs(it.epochMillis - epoch) }
                if (matchedAuto != null) {
                    consumedNotifications += matchedAuto.orderId
                    duplicateOfNotification++
                    if (record.isTransfer && !matchedAuto.isTransfer) {
                        db.markTransfer(listOf(matchedAuto.orderId), "bill-xfer-${billOrderId(record)}")
                    }
                    val enriched = enrichExistingEntry(
                        existing = matchedAuto,
                        merchant = learnedPeer,
                        paymentMethod = if (record.isTransfer) "" else record.method,
                        productName = record.item,
                        extraNote = record.note,
                        kindHint = record.kind,
                    )
                    if (enriched) enrichedExisting++
                    return@forEachIndexed
                }

                val orderId = billOrderId(record)
                val transferGroupId = if (record.isTransfer) "bill-xfer-$orderId" else null
                val counterAccountId = if (record.isTransfer && routedAccountId != channelAccountId) routedAccountId else null
                val inserted = db.insert(
                    LedgerEntry(
                        orderId = orderId,
                        timeText = timeText,
                        epochMillis = epoch,
                        amountCents = record.amountCents,
                        isIncome = isIncome,
                        kind = record.kind.ifBlank { if (record.isTransfer) "内部转账" else "账单导入" },
                        merchant = learnedPeer.ifBlank { if (record.isTransfer) record.kind.ifBlank { "内部转账" } else "未知商户" },
                        payName = record.method.ifBlank { record.kind },
                        balanceCents = 0,
                        toAccount = counterAccountId ?: "",
                        category = if (record.isTransfer) {
                            "充值"
                        } else {
                            resolveCategory(
                                merchant = learnedPeer.ifBlank { record.peer + record.item },
                                kind = record.kind,
                                payName = record.method,
                                toAccount = "",
                                rawMerchant = rawPeer,
                            )
                        },
                        note = detailNote,
                        manual = false,
                        accountId = targetAccountId,
                        source = EntrySource.IMPORT,
                        rawText = listOf(timeText, record.peer, record.item, record.status)
                            .filter { it.isNotBlank() }
                            .joinToString(" | "),
                        isTransfer = record.isTransfer,
                        transferGroupId = transferGroupId,
                    ),
                )
                if (inserted) {
                    imported++
                    // 若提现/充值命中的银行卡也在本机启用了自定义账户，同步写入对应对手腿保持两头平衡
                    if (counterAccountId != null && transferGroupId != null) {
                        val feeCents = if (!isIncome) extractServiceFeeCents(record.note) else 0L
                        val counterAmount = (record.amountCents - feeCents).coerceAtLeast(0L)
                        if (counterAmount > 0L) {
                            db.insert(
                                LedgerEntry(
                                    orderId = "$orderId-pair",
                                    timeText = timeText,
                                    epochMillis = epoch,
                                    amountCents = counterAmount,
                                    isIncome = !isIncome,
                                    kind = record.kind.ifBlank { "内部转账" },
                                    merchant = if (!isIncome) "转入自 ${record.platform.label}" else "转出至 ${record.platform.label}",
                                    payName = record.method.ifBlank { record.kind },
                                    balanceCents = 0,
                                    toAccount = channelAccountId,
                                    category = "充值",
                                    note = detailNote,
                                    manual = false,
                                    accountId = counterAccountId,
                                    source = EntrySource.IMPORT,
                                    rawText = listOf(timeText, record.kind, record.method, record.status)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" | "),
                                    isTransfer = true,
                                    transferGroupId = transferGroupId,
                                ),
                            )
                        }
                    }
                } else {
                    alreadyImported++
                }
            }
        }

        // 导进来的金额可能正好和校园卡充值是一笔，重新扫一遍配对
        rebuildTransferPairs()

        return ImportSummary(
            platformLabel = platformLabel,
            imported = imported,
            duplicateOfNotification = duplicateOfNotification,
            alreadyImported = alreadyImported,
            reconciledPending = reconciledPending,
            skippedRows = skippedRows,
            warnings = warnings,
            enrichedExisting = enrichedExisting,
        )
    }

    /** 账单里的时间各式各样（含 Excel 序列号日期），统一成 yyyy-MM-dd HH:mm:ss */
    private fun normalizeTime(raw: String): String = BillImporter.normalizeBillTime(raw)

    /** 提取微信零钱提现备注中的「服务费¥0.20」（未写明时返回 0） */
    private fun extractServiceFeeCents(note: String): Long {
        if (note.isBlank()) return 0L
        val m = SERVICE_FEE_RE.find(note) ?: return 0L
        return BillImporter.parseAmountCents(m.groupValues[1]) ?: 0L
    }

    private fun billOrderId(record: BillImporter.BillRecord): String {
        val idPart = record.orderId.ifBlank {
            // 没有交易单号就用内容拼一个稳定的键，仍然能挡住重复导入
            "${record.timeText}-${record.amountCents}-${record.peer}-${record.item}"
        }
        return "bill-${record.platform.name.lowercase()}-$idPart"
    }

    private fun channelAccountIdFor(platform: BillImporter.Platform): String? = when (platform) {
        BillImporter.Platform.WECHAT -> ensureChannelAccount(AccountType.WECHAT).id
        BillImporter.Platform.ALIPAY -> ensureChannelAccount(AccountType.ALIPAY).id
        BillImporter.Platform.UNKNOWN -> null
    }

    /** 账户已存在就保持原样（包括用户关掉的状态），不存在才创建 */
    private fun ensureChannelAccount(type: AccountType): Account {
        val id = if (type == AccountType.WECHAT) AccountIds.WECHAT else AccountIds.ALIPAY
        return db.account(id) ?: enableChannelAccount(type)
    }

    // ---------------------------------------------------------------- 账户

    fun accounts(): List<Account> = db.accounts()

    fun account(id: String): Account? = db.account(id)

    fun campusAccountId(school: String = schoolId): String = AccountIds.campus(school)

    /** 保证校园卡账户存在（首次启动或换学校时调用） */
    fun ensureCampusAccount(school: String = schoolId): Account {
        val id = AccountIds.campus(school)
        val profile = SchoolRegistry.resolve(school, customSchools()) ?: SchoolRegistry.default
        db.ensureAccount(
            Account(
                id = id,
                name = profile.displayName + "校园卡",
                type = AccountType.CAMPUS_CARD,
                schoolId = profile.id,
                balanceManual = false,
                enabled = true,
                sortOrder = 0,
            ),
        )
        return db.account(id)!!
    }

    /**
     * 启用一个通知渠道账户（微信/支付宝）。
     * 余额由用户手动维护，所以这里只在账户不存在时创建，不覆盖已填过的余额。
     */
    fun enableChannelAccount(type: AccountType, balanceCents: Long? = null): Account {
        val id = when (type) {
            AccountType.WECHAT -> AccountIds.WECHAT
            AccountType.ALIPAY -> AccountIds.ALIPAY
            else -> throw IllegalArgumentException("不是通知渠道账户：$type")
        }
        val name = if (type == AccountType.WECHAT) "微信" else "支付宝"
        val existing = db.account(id)
        val account = Account(
            id = id,
            name = name,
            type = type,
            schoolId = null,
            balanceCents = balanceCents ?: existing?.balanceCents ?: 0L,
            balanceManual = true,
            enabled = true,
            sortOrder = if (type == AccountType.WECHAT) 1 else 2,
        )
        if (existing == null) db.ensureAccount(account) else db.updateAccount(account)
        return db.account(id)!!
    }

    /** 新增自定义账户（现金 / 储蓄卡 / 信用卡 / 花呗等，复用 AccountType.OTHER） */
    fun addCustomAccount(
        name: String,
        initialBalanceCents: Long = 0L,
        matchRule: String = "",
    ): Account {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "账户名称不能为空" }
        val existingCount = db.accounts().count { it.type == AccountType.OTHER }
        val id = "other-${System.currentTimeMillis()}-${(100..999).random()}"
        val account = Account(
            id = id,
            name = cleanName,
            type = AccountType.OTHER,
            schoolId = null,
            balanceCents = initialBalanceCents,
            balanceManual = true,
            enabled = true,
            sortOrder = 10 + existingCount,
        )
        db.ensureAccount(account)
        db.putMeta(snapshotKey(id), throttle.now().toString())
        if (matchRule.isNotBlank()) {
            db.putMeta(matchRuleKey(id), matchRule.trim())
        }
        return db.account(id) ?: account
    }

    /** 读取各自定义账户的附加付款方式匹配规则（accountId → 银行/尾号提示） */
    fun accountMatchRules(): Map<String, String> =
        db.allMeta()
            .filterKeys { it.startsWith(ACCOUNT_MATCH_RULE_PREFIX) }
            .mapKeys { (k, _) -> k.removePrefix(ACCOUNT_MATCH_RULE_PREFIX) }
            .filterValues { it.isNotBlank() }

    /** 为自定义账户设置或清空「银行/尾号」附加匹配规则（账户名本身已含银行+尾号时也可留空） */
    fun setAccountMatchRule(accountId: String, rule: String): Boolean {
        val existing = db.account(accountId) ?: return false
        if (existing.type != AccountType.OTHER) return false
        db.putMeta(matchRuleKey(accountId), rule.trim())
        return true
    }

    /**
     * 根据付款方式（如「招商银行储蓄卡(1234)」「花呗」）决定最终入账账户：
     *  - 若命中已启用的自定义银行卡/信用账户 → 自动归入该账户；
     *  - 未命中（如「零钱」「余额」或尚未添加该银行卡）→ 保持原微信/支付宝账户。
     */
    fun resolvePaymentAccountId(channelAccountId: String, paymentMethod: String): String {
        if (paymentMethod.isBlank()) return channelAccountId
        val customAccounts = db.accounts().filter { it.enabled && it.type == AccountType.OTHER }
        if (customAccounts.isEmpty()) return channelAccountId
        return PaymentAccountMatcher.matchAccountId(
            paymentMethod = paymentMethod,
            customAccounts = customAccounts,
            extraRules = accountMatchRules(),
        ) ?: channelAccountId
    }

    /**
     * 一键把历史微信/支付宝非手动账目按「付款方式（银行 + 尾号）」重配到对应的已启用自定义账户。
     * 仅移动明确命中的记录，不影响手动记账、校园卡流水和待确认记录。
     */
    fun rerouteHistoryByPaymentMethod(): Int {
        val customAccounts = db.accounts().filter { it.enabled && it.type == AccountType.OTHER }
        if (customAccounts.isEmpty()) return 0
        val rules = accountMatchRules()
        var moved = 0
        db.inTransaction {
            val all = db.allUnlimited()
            for (entry in all) {
                if (entry.manual || entry.kind == KIND_NEEDS_REVIEW) continue
                if (entry.accountId != AccountIds.WECHAT && entry.accountId != AccountIds.ALIPAY) continue
                val method = PaymentAccountMatcher.extractPaymentMethod(entry)
                if (method.isEmpty()) continue
                val target = PaymentAccountMatcher.matchAccountId(method, customAccounts, rules) ?: continue
                if (target != entry.accountId) {
                    db.updateEntryAccount(entry.orderId, target)
                    moved++
                }
            }
        }
        if (moved > 0) AccessibilityState.notifyLedgerChanged()
        return moved
    }

    private fun matchRuleKey(accountId: String): String = "$ACCOUNT_MATCH_RULE_PREFIX$accountId"

    fun renameCustomAccount(accountId: String, newName: String): Boolean {
        val clean = newName.trim()
        if (clean.isEmpty()) return false
        val existing = db.account(accountId) ?: return false
        if (existing.type != AccountType.OTHER) return false
        db.updateAccount(existing.copy(name = clean))
        return true
    }

    fun setCustomAccountEnabled(accountId: String, enabled: Boolean): Account? {
        val existing = db.account(accountId) ?: return null
        if (existing.type != AccountType.OTHER) return existing
        val updated = existing.copy(enabled = enabled)
        db.updateAccount(updated)
        return updated
    }

    /** 仅当自定义账户下没有任何关联流水时允许删除，防止产生孤儿流水 */
    fun deleteCustomAccount(accountId: String): Boolean {
        val existing = db.account(accountId) ?: return false
        if (existing.type != AccountType.OTHER) return false
        if (db.byAccount(accountId, limit = 1).isNotEmpty()) return false
        db.deleteAccount(accountId)
        db.putMeta(matchRuleKey(accountId), "")
        return true
    }

    /**
     * 微信/支付宝余额录入。
     *
     * **同时记录快照时刻**：用户填的是「现在这一刻的余额」，
     * 之后这个账户的每一笔收支都会自动加减（见 [currentBalanceCents]）。
     * 老实现只存了一个数字，所以流水进进出出、余额纹丝不动 —— 那是错的。
     */
    fun setAccountBalance(accountId: String, balanceCents: Long) {
        db.updateAccountBalance(accountId, balanceCents)
        db.putMeta(snapshotKey(accountId), throttle.now().toString())
    }

    /** 该账户余额快照的时刻（0 表示没设过） */
    fun balanceSnapshotAt(accountId: String): Long =
        db.getMeta(snapshotKey(accountId))?.toLongOrNull() ?: 0L

    /**
     * 账户**当前**余额。
     *
     * - 校园卡（`balanceManual = false`）：直接是同步写入的权威余额
     * - 微信/支付宝（`balanceManual = true`）：**快照 + 快照之后的流水**
     *
     * 这样通知抓进来的收支会自动改变余额，删掉一笔记录余额也会跟着回退。
     * 快照之前的流水不再重复计入（那些已经包含在快照里了）。
     */
    fun currentBalanceCents(account: Account, entries: List<LedgerEntry>? = null): Long {
        if (!account.balanceManual) return account.balanceCents
        val since = balanceSnapshotAt(account.id)
        val delta = if (entries == null) {
            // 直接走 SQL 聚合：不受 2000 条查询截断影响，也不必把全表拉进内存
            db.sumSignedAfter(account.id, since)
        } else {
            entries
                .filter { it.accountId == account.id && it.epochMillis > since }
                .sumOf { it.signedCents }
        }
        return account.balanceCents + delta
    }

    /** 快照之后这个账户发生了几笔（界面上用来说明余额为什么变了） */
    fun entriesSinceSnapshot(accountId: String): Int {
        val since = balanceSnapshotAt(accountId)
        return db.countAfter(accountId, since)
    }

    private fun snapshotKey(accountId: String) = "balance_snapshot_at:$accountId"

    fun accountEntries(accountId: String): List<LedgerEntry> = db.byAccount(accountId)

    /**
     * 校园卡最近一次同步到的余额（分）。App 重启后卡信息不在内存里，用它兜底显示。
     * v2 起余额存在账户表里；仍兼容 v1 的老数据（meta 或最近一笔带余额的流水）。
     */
    fun lastKnownBalanceCents(school: String = schoolId): Long? {
        db.account(AccountIds.campus(school))?.let { if (it.balanceCents > 0) return it.balanceCents }
        db.getMeta(KEY_CARD_BALANCE)?.toLongOrNull()?.let { return it }
        return db.latestEntryBalanceCents()
    }

    // ---------------------------------------------------------------- 内部转账

    /**
     * 新插入一笔后，尝试与另一个账户里方向相反的那笔配成「内部转账」。
     * 典型场景：微信支出 ⇄ 校园卡充值。配对后两条都标记为转账，不再计入收支统计。
     * @return 配对组的 id；没配上返回 null
     */
    fun tryPairTransfer(orderId: String): String? {
        val fresh = db.byOrderId(orderId) ?: return null
        if (fresh.isTransfer || fresh.transferGroupId != null) return null
        val window = TransferMatcher.DEFAULT_WINDOW_MILLIS
        val candidates = db.between(fresh.epochMillis - window, fresh.epochMillis + window)
        val counterpart = TransferMatcher.findCounterpart(fresh, candidates) ?: return null
        val groupId = groupIdFor(fresh.orderId, counterpart.orderId)
        db.markTransfer(listOf(fresh.orderId, counterpart.orderId), groupId)
        return groupId
    }

    /**
     * 全量重扫配对。导入账单、或首次开启通知监听之后调用，
     * 把当时因为「对手方还没记进来」而没配上的补上。
     * @return 新增的配对组数
     */
    fun rebuildTransferPairs(): Int {
        val entries = db.all(limit = MAX_SCAN).sortedBy { it.epochMillis }
        val used = HashSet<String>()
        val window = TransferMatcher.DEFAULT_WINDOW_MILLIS
        val matchedPairs = ArrayList<Pair<String, String>>()

        // 已按时间正序排列，用滑动窗口在内存里直接找对手方，避免 O(N) 次 SQLite 查询
        var winStart = 0
        var winEnd = 0
        for (i in entries.indices) {
            val entry = entries[i]
            if (entry.isTransfer || entry.transferGroupId != null || used.contains(entry.orderId)) continue
            while (winStart < entries.size && entries[winStart].epochMillis < entry.epochMillis - window) {
                winStart++
            }
            if (winEnd < winStart) winEnd = winStart
            while (winEnd < entries.size && entries[winEnd].epochMillis <= entry.epochMillis + window) {
                winEnd++
            }
            val candidates = ArrayList<LedgerEntry>()
            for (j in winStart until winEnd) {
                val c = entries[j]
                if (!used.contains(c.orderId) && !c.isTransfer && c.transferGroupId == null) {
                    candidates += c
                }
            }
            val counterpart = TransferMatcher.findCounterpart(entry, candidates) ?: continue
            matchedPairs += entry.orderId to counterpart.orderId
            used += entry.orderId
            used += counterpart.orderId
        }
        if (matchedPairs.isEmpty()) return 0
        db.inTransaction {
            matchedPairs.forEach { (a, b) ->
                db.markTransfer(listOf(a, b), groupIdFor(a, b))
            }
        }
        return matchedPairs.size
    }

    /** 用户手工解除配对 */
    fun unpairTransfer(groupId: String) = db.clearTransferMarks(groupId)

    /**
     * 手动把一条记录标成（或取消）"内部转账"，即不计入收支。
     *
     * 为什么必须有手动这条路：自动配对要求**两条腿都看得到**。
     * 银行卡 → 微信零钱充值、提现到银行卡、信用卡还款这些，另一半只存在于银行短信里，
     * 本 App 永远看不到，所以自动配对不可能成功 —— 只能让用户自己说一声。
     *
     * 用 `manual-<orderId>` 当分组号，和自动配对的 `transfer-a+b` 区分开：
     * 取消时按分组号清，不会误伤自动配好的那一对。
     */
    /** 监听服务每次被系统绑上时记一笔，用于自检"权限在但服务没绑" */
    fun markListenerConnected() {
        db.putMeta(KEY_LISTENER_CONNECTED_AT, System.currentTimeMillis().toString())
    }

    /** 上次连上的时间戳；0 = 从没连上过 */
    fun listenerLastConnectedAt(): Long =
        db.getMeta(KEY_LISTENER_CONNECTED_AT)?.toLongOrNull() ?: 0L

    fun markAsTransfer(orderId: String, on: Boolean) {
        val groupId = "manual-$orderId"
        if (on) {
            db.markTransfer(listOf(orderId), groupId)
        } else {
            val existing = db.byOrderId(orderId)
            val existingGroup = existing?.transferGroupId
            if (!existingGroup.isNullOrBlank()) {
                db.clearTransferMarks(existingGroup)
            }
            db.clearTransferMarks(groupId)
            // 兜底：彻底修复历史或手动单边标记（transferGroupId == null）无法取消的问题
            db.clearTransferByOrderId(orderId)
        }
    }

    fun transferGroup(groupId: String): List<LedgerEntry> = db.transferGroup(groupId)

    private fun groupIdFor(a: String, b: String): String = "transfer-$a+$b"

    // ---------------------------------------------------------------- 本机账号

    fun hasLocalAccount(): Boolean = db.localAccount() != null

    fun localUsername(): String? = db.localAccount()?.username

    /** 注册本机账号。@return 成功返回 null，失败返回可直接显示给用户的原因 */
    fun registerLocalAccount(username: String, password: String, confirm: String): String? {
        LocalAuth.validateRegistration(username, password, confirm)?.let { return it }
        if (hasLocalAccount()) return "本机已经有账号了，请直接登录"

        val salt = LocalAuth.newSalt()
        val now = System.currentTimeMillis()
        db.saveLocalAccount(
            LocalAccount(
                username = username.trim(),
                passwordHash = LocalAuth.hash(password, salt),
                salt = salt,
                iterations = LocalAuth.PBKDF2_ITERATIONS,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return null
    }

    /** 校验本机账号登录。@return 成功返回 null，失败返回原因 */
    fun verifyLocalLogin(username: String, password: String): String? {
        val account = db.localAccount() ?: return "本机还没有账号，请先注册"

        // 注意：用户名不对时**也要走一遍哈希计算**，并且返回与「密码错」完全相同的提示。
        // 否则可以从响应快慢 / 提示差异反推出「哪个用户名存在」。
        val nameMatches = account.username == username.trim()
        val passwordMatches = LocalAuth.verify(
            password, account.salt, account.iterations, account.passwordHash,
        )
        return if (nameMatches && passwordMatches) null else "用户名或密码不正确"
    }

    /** 修改本机账号密码。@return 成功返回 null，失败返回原因 */
    fun changeLocalPassword(oldPassword: String, newPassword: String, confirm: String): String? {
        val account = db.localAccount() ?: return "本机还没有账号"
        if (!LocalAuth.verify(oldPassword, account.salt, account.iterations, account.passwordHash)) {
            return "当前密码不正确"
        }
        LocalAuth.validatePassword(newPassword)?.let { return it }
        if (newPassword != confirm) return "两次输入的新密码不一致"

        // 改密码时顺便换盐：旧哈希即便泄漏也不能复用
        val salt = LocalAuth.newSalt()
        db.saveLocalAccount(
            account.copy(
                passwordHash = LocalAuth.hash(newPassword, salt),
                salt = salt,
                iterations = LocalAuth.PBKDF2_ITERATIONS,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return null
    }

    /**
     * 注销本机账号。只删账号本身，**账本数据不动**。
     * （真要清空数据得在系统设置里清除 App 数据，这是刻意分开的两件事。）
     */
    fun deleteLocalAccount() = db.deleteLocalAccount()

    /**
     * 用户是否明确表示过「先不绑定校园卡」。
     *
     * **必须持久化**：只存在内存里的话，每次冷启动都会把人再拦回绑定页 ——
     * 那就等于把「一进来只有校园卡登录」的老毛病换个形式又犯一遍。
     * 想绑的时候，主页上有「去绑定校园卡」。
     */
    fun isCampusBindSkipped(): Boolean = db.getMeta(KEY_BIND_SKIPPED) == "1"

    fun setCampusBindSkipped(skipped: Boolean) {
        db.putMeta(KEY_BIND_SKIPPED, if (skipped) "1" else "0")
    }

    /**
     * 登录会话是否保持。
     *
     * 用户的明确要求：「每次进入都要重新输密码很麻烦」。所以注册/解锁后把会话记下来，
     * 重启直接进；**只有用户主动点「锁定」才需要重新输密码**。
     *
     * ⚠️ 诚实说明：这只是**界面层**的锁。账本数据本身没有加密，
     *    能拿到设备数据目录的人可以直接读数据库、也可以把这个标记改回去。
     *    它防的是「手机被别人顺手拿到」，不是拿到设备数据的攻击者。
     *    要做到后者得用密码派生密钥加密数据库，那是另一个量级的改动。
     */
    fun isSessionUnlocked(): Boolean = db.getMeta(KEY_SESSION_UNLOCKED) == "1"

    fun setSessionUnlocked(unlocked: Boolean) {
        db.putMeta(KEY_SESSION_UNLOCKED, if (unlocked) "1" else "0")
    }

    /**
     * 首次运行的权限引导是否走过了。
     * 只问一次 —— 之后想改去「我的 → 绑定中心 → 通知权限、教程与自检」。
     */
    fun isPermissionsOnboarded(): Boolean = db.getMeta(KEY_PERMISSIONS_DONE) == "1"

    fun setPermissionsOnboarded(done: Boolean) {
        db.putMeta(KEY_PERMISSIONS_DONE, if (done) "1" else "0")
    }

    // ---------------------------------------------------------------- 通知来源白名单

    /**
     * 这些字**永远不能**当发送方白名单：它们是 App 名字，不是支付发送方。
     *
     * 「支付宝」曾经写在默认值里。而支付宝的**每一条**通知标题都带这两个字，
     * 于是整个支付宝的通知都被当成"可信支付来源"，正文里随便一个数字就变成一笔账
     * （真机反馈：支付宝的通知几乎全被抓了）。
     *
     * 关键点：这里在**读取时**过滤，而不是只改 [PaymentNotificationParser.DEFAULT_SENDERS]。
     * 默认值在第一次运行时就写进数据库了，光改默认值对已经装过的用户不生效。
     */
    private val BANNED_SENDERS = listOf("支付宝")

    /**
     * 支付通知的发送方白名单（通知**标题**里出现即认为是支付通知）。
     *
     * 这是「先筛一道」的硬门槛：聊天消息的标题是联系人/群名，过不了这一关。
     * 用户可以增删 —— 因为没人能凭空知道每个微信版本把支付通知的标题写成什么。
     */
    fun senders(): List<String> {
        val stored = db.getMeta(KEY_NOTIF_SENDERS)
        val raw = if (stored.isNullOrBlank()) {
            PaymentNotificationParser.DEFAULT_SENDERS
        } else {
            stored.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                .ifEmpty { PaymentNotificationParser.DEFAULT_SENDERS }
        }
        // 永远并入预置项：用户可能误删了「微信支付」，
        // 删掉之后真实扣费通知就会被当成"来源不可信"而漏记（真机反馈）。
        val merged = raw + PaymentNotificationParser.DEFAULT_SENDERS.filter { d ->
            raw.none { it.equals(d, ignoreCase = true) }
        }
        return merged.filterNot { name -> BANNED_SENDERS.any { it.equals(name, ignoreCase = true) } }
    }

    /** @return true 表示新增成功；false 表示已存在、为空、或是不允许的 App 名 */
    fun addSender(sender: String): Boolean {
        val name = sender.trim()
        if (name.isEmpty()) return false
        // 不允许把 App 名字加回来
        if (BANNED_SENDERS.any { it.equals(name, ignoreCase = true) }) return false
        val current = senders()
        if (current.any { it.equals(name, ignoreCase = true) }) return false
        db.putMeta(KEY_NOTIF_SENDERS, (current + name).joinToString("\n"))
        return true
    }

    fun removeSender(sender: String) {
        db.putMeta(KEY_NOTIF_SENDERS, senders().filterNot { it == sender }.joinToString("\n"))
    }

    fun resetSenders() {
        db.putMeta(KEY_NOTIF_SENDERS, "")
    }

    /**
     * 支付通知的**渠道白名单**（通知渠道 id 命中即认为是支付通知）。
     *
     * 比标题白名单更硬的结构性信号：微信支付走的是它自己的通知渠道，
     * 和聊天消息根本不是一个渠道 —— 标题可以被版本改得面目全非，渠道 id 稳定得多。
     *
     * 默认是空的：渠道 id 因手机/版本而异，只能让用户从诊断里看到后自己加。
     */
    fun channels(): List<String> {
        val stored = db.getMeta(KEY_NOTIF_CHANNELS) ?: return emptyList()
        return stored.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** @return true 表示新增成功；false 表示已存在或为空 */
    fun addChannel(channelId: String): Boolean {
        val id = channelId.trim()
        if (id.isEmpty()) return false
        val current = channels()
        if (current.any { it.equals(id, ignoreCase = true) }) return false
        db.putMeta(KEY_NOTIF_CHANNELS, (current + id).joinToString("\n"))
        return true
    }

    fun removeChannel(channelId: String) {
        db.putMeta(KEY_NOTIF_CHANNELS, channels().filterNot { it == channelId }.joinToString("\n"))
    }

    fun resetChannels() {
        db.putMeta(KEY_NOTIF_CHANNELS, "")
    }

    // ---------------------------------------------------------------- 主题

    /** 主题色（[com.morchid.ecardledger.ui.AkAccent] 的枚举名）；空串 = 用默认的水色 */
    fun themeAccent(): String = db.getMeta(KEY_THEME_ACCENT).orEmpty()

    fun setThemeAccent(name: String) {
        db.putMeta(KEY_THEME_ACCENT, name)
    }

    /** 底色（[com.morchid.ecardledger.ui.AkBase] 的枚举名）；空串 = 用默认的半透明 */
    fun themeBase(): String = db.getMeta(KEY_THEME_BASE).orEmpty()

    fun setThemeBase(name: String) {
        db.putMeta(KEY_THEME_BASE, name)
    }

    /** 资产隐私掩码：隐藏总资产与各账户余额数字（显示为 ****） */
    fun isBalanceHidden(): Boolean = db.getMeta(KEY_BALANCE_HIDDEN) == "1"

    fun setBalanceHidden(hidden: Boolean) {
        db.putMeta(KEY_BALANCE_HIDDEN, if (hidden) "1" else "0")
    }

    // ---------------------------------------------------------------- 资产页：今日 / 省钱计划 / 图片

    /**
     * 今日收支与省钱计划。
     *
     * 口径：**不含内部转账**（左右口袋，不是真花钱），也**不含待确认**（金额还没认出来）。
     */
    data class TodayTotals(
        val incomeCents: Long,
        val spentCents: Long,
        val budgetCents: Long,
    ) {
        val hasBudget: Boolean get() = budgetCents > 0

        /** 超出每日额度的部分；没设额度或没超就是 0 */
        val overBudgetCents: Long
            get() = if (hasBudget) (spentCents - budgetCents).coerceAtLeast(0L) else 0L

        val isOverBudget: Boolean get() = overBudgetCents > 0L
    }

    /** 今日 00:00（按学校时区）的毫秒时间戳 —— 「今日」是本地日历概念，不能用 UTC 算 */
    fun startOfTodayMillis(): Long {
        val zone = java.util.TimeZone.getTimeZone(schoolProfile().timeZoneId)
        val cal = java.util.Calendar.getInstance(zone)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * 今日有效收支明细（按时间倒序）。
     * 口径与 [todayTotals] 严格一致：排除待确认、内部转账及未启用账户。
     */
    fun todayEntries(enabledIds: Set<String> = enabledAccountIds()): List<LedgerEntry> {
        val start = startOfTodayMillis()
        return db.entriesSince(start).filter {
            it.kind != KIND_NEEDS_REVIEW &&
                !it.isTransfer &&
                it.accountId in enabledIds
        }
    }

    fun todayTotals(today: List<LedgerEntry>? = null): TodayTotals {
        val list = today ?: todayEntries()
        return TodayTotals(
            incomeCents = list.filter { it.isIncome }.sumOf { it.amountCents },
            spentCents = list.filter { !it.isIncome }.sumOf { it.amountCents },
            budgetCents = effectiveBudgetCents(),
        )
    }

    private fun enabledAccountIds(): Set<String> =
        db.accounts().filter { it.enabled }.map { it.id }.toSet()

    /** 省钱计划周期：每日额度 / 月度总预算 */
    enum class BudgetPeriod { DAILY, MONTHLY }

    /** 月度总预算进度摘要 */
    data class MonthBudgetSummary(
        val spentCents: Long,
        val budgetCents: Long,
        val remainingDaysInMonth: Int,
    ) {
        val hasBudget: Boolean get() = budgetCents > 0L
        val remainingCents: Long get() = (budgetCents - spentCents).coerceAtLeast(0L)
        val overBudgetCents: Long
            get() = if (hasBudget) (spentCents - budgetCents).coerceAtLeast(0L) else 0L
        val isOverBudget: Boolean get() = overBudgetCents > 0L
        val dailyAllowanceCents: Long
            get() = if (hasBudget && !isOverBudget && remainingDaysInMonth > 0) {
                remainingCents / remainingDaysInMonth
            } else {
                0L
            }
    }

    /** 本月 1 日 00:00（按学校时区）的毫秒时间戳 */
    fun startOfMonthMillis(nowMillis: Long = System.currentTimeMillis()): Long {
        val zone = SchoolTime.zoneOf(schoolProfile().timeZoneId)
        val cal = Calendar.getInstance(zone).apply {
            timeInMillis = nowMillis
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    /** 计算本月总预算使用进度与剩余天数日均可用额度 */
    fun monthBudgetSummary(
        enabledIds: Set<String> = enabledAccountIds(),
        nowMillis: Long = System.currentTimeMillis(),
    ): MonthBudgetSummary {
        val zone = SchoolTime.zoneOf(schoolProfile().timeZoneId)
        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }
        val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val todayDay = cal.get(Calendar.DAY_OF_MONTH)
        val remainingDays = (maxDay - todayDay + 1).coerceAtLeast(1)
        val start = startOfMonthMillis(nowMillis)
        val spent = db.entriesSince(start)
            .filter {
                it.kind != KIND_NEEDS_REVIEW &&
                    !it.isTransfer &&
                    !it.isIncome &&
                    it.accountId in enabledIds
            }
            .sumOf { it.amountCents }
        return MonthBudgetSummary(
            spentCents = spent,
            budgetCents = effectiveMonthlyBudgetCents(),
            remainingDaysInMonth = remainingDays,
        )
    }

    fun budgetPeriod(): BudgetPeriod = when (db.getMeta(KEY_BUDGET_PERIOD)) {
        BudgetPeriod.MONTHLY.name -> BudgetPeriod.MONTHLY
        else -> BudgetPeriod.DAILY
    }

    fun setBudgetPeriod(period: BudgetPeriod) {
        db.putMeta(KEY_BUDGET_PERIOD, period.name)
    }

    /** 存下来的每日额度（分）。**不受开关影响** —— 「自由支出」只是关掉它，不清空数字 */
    fun dailyBudgetCents(): Long =
        db.getMeta(KEY_DAILY_BUDGET)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

    /** 存下来的月度总预算（分）。不受开关影响 */
    fun monthlyBudgetCents(): Long =
        db.getMeta(KEY_MONTHLY_BUDGET)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

    /** 省钱计划是否启用（false = 自由支出，但额度还留着） */
    fun isBudgetEnabled(): Boolean = (db.getMeta(KEY_BUDGET_ENABLED) ?: "1") == "1"

    /** 生效中的每日额度：关掉省钱计划或切换到月度预算时返回 0 */
    fun effectiveBudgetCents(): Long =
        if (isBudgetEnabled() && budgetPeriod() == BudgetPeriod.DAILY) dailyBudgetCents() else 0L

    /** 生效中的月度总预算：关掉省钱计划或切换到每日计划时返回 0 */
    fun effectiveMonthlyBudgetCents(): Long =
        if (isBudgetEnabled() && budgetPeriod() == BudgetPeriod.MONTHLY) monthlyBudgetCents() else 0L

    /** 保存每日额度并启用每日省钱计划 */
    fun setDailyBudget(cents: Long) {
        val value = cents.coerceAtLeast(0L)
        db.putMeta(KEY_DAILY_BUDGET, value.toString())
        db.putMeta(KEY_BUDGET_PERIOD, BudgetPeriod.DAILY.name)
        db.putMeta(KEY_BUDGET_ENABLED, if (value > 0L) "1" else "0")
    }

    /** 保存月度总预算并启用月度预算模式 */
    fun setMonthlyBudget(cents: Long) {
        val value = cents.coerceAtLeast(0L)
        db.putMeta(KEY_MONTHLY_BUDGET, value.toString())
        db.putMeta(KEY_BUDGET_PERIOD, BudgetPeriod.MONTHLY.name)
        db.putMeta(KEY_BUDGET_ENABLED, if (value > 0L) "1" else "0")
    }

    /**
     * 只切开关，**不动额度**。
     * 真机反馈：「点了自由支出再切回省钱计划，原来存的额度就没了」——
     * 因为老实现是直接把额度写成 0。现在额度留着，切回去还在。
     */
    fun setBudgetEnabled(enabled: Boolean) {
        db.putMeta(KEY_BUDGET_ENABLED, if (enabled) "1" else "0")
    }

    // ---------------------------------------------------------------- 资产页顶部轮换图

    /**
     * 轮换图的引用列表。
     *
     * 每一项是 `asset:文件名`（打包进 App 的预置图）或 `file:绝对路径`（用户自己传的）。
     * 默认给两张预置风景图；用户加过之后就只用自己的列表（可以删到只剩自己的）。
     */
    fun heroImages(): List<String> {
        val stored = db.getMeta(KEY_HERO_IMAGES)
        if (stored.isNullOrBlank()) return DEFAULT_HERO_IMAGES
        val list = stored.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        return list.ifEmpty { DEFAULT_HERO_IMAGES }
    }

    /** @return true 表示新增成功；false 表示已存在或无效 */
    fun addHeroImage(ref: String): Boolean {
        val value = ref.trim()
        if (value.isEmpty()) return false
        val current = heroImages()
        if (current.any { it == value }) return false
        db.putMeta(KEY_HERO_IMAGES, (current + value).joinToString("\n"))
        return true
    }

    fun removeHeroImage(ref: String) {
        db.putMeta(KEY_HERO_IMAGES, heroImages().filterNot { it == ref }.joinToString("\n"))
    }

    fun resetHeroImages() {
        db.putMeta(KEY_HERO_IMAGES, "")
    }

    /** 切换为内置的 Gemini 极光星云顶图 */
    fun setGeminiHeroImage() {
        db.putMeta(KEY_HERO_IMAGES, GEMINI_HERO_IMAGE)
    }

    /** 切换为指定单张内置品牌矢量头图 */
    fun setSingleHeroImage(ref: String) {
        db.putMeta(KEY_HERO_IMAGES, ref.trim())
    }

    // ---------------------------------------------------------------- 头像

    /** 头像引用：`file:绝对路径`；空串表示没设 */
    fun avatarRef(): String = db.getMeta(KEY_AVATAR)?.trim().orEmpty()

    fun setAvatar(ref: String) {
        db.putMeta(KEY_AVATAR, ref.trim())
    }

    // ---------------------------------------------------------------- 通知诊断

    /**
     * 通知诊断开关，**默认关闭**。
     * 打开后会把收到的通知标题/正文（截断）记在本机，便于排查「为什么这条没记上」。
     */
    fun isNotificationDiagnosticsOn(): Boolean = db.getMeta(KEY_NOTIF_DIAGNOSTICS) == "1"

    fun setNotificationDiagnostics(on: Boolean) {
        db.putMeta(KEY_NOTIF_DIAGNOSTICS, if (on) "1" else "0")
    }

    /** 最近的判定记录（新的在前） */
    fun notificationLog(): List<NotificationLogEntry> =
        db.getMeta(KEY_NOTIF_LOG)
            ?.split('\n')
            ?.mapNotNull { line -> parseLogLine(line) }
            ?.reversed()
            ?: emptyList()

    fun appendNotificationLog(entry: NotificationLogEntry) {
        val line = listOf(
            entry.timeMillis.toString(),
            entry.packageName,
            entry.title.take(60),
            entry.text.take(80),
            entry.verdict,
            entry.reason.take(60),
            entry.channelId.take(60),
        ).joinToString(LOG_SEPARATOR)
        val existing = db.getMeta(KEY_NOTIF_LOG)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
        // 只留最近的若干条：诊断是临时工具，不该无限增长
        val kept = (existing + line).takeLast(MAX_LOG_ENTRIES)
        db.putMeta(KEY_NOTIF_LOG, kept.joinToString("\n"))
    }

    fun clearNotificationLog() {
        db.putMeta(KEY_NOTIF_LOG, "")
    }

    // ---------------------------------------------------------------- 无障碍支付页静默读取

    /** 应用内暂停开关（默认开启：只要用户在系统设置里打开了无障碍服务，就立刻生效） */
    fun isAccessibilityCaptureEnabled(): Boolean =
        (db.getMeta(KEY_A11Y_CAPTURE_ENABLED) ?: "1") == "1"

    fun setAccessibilityCaptureEnabled(on: Boolean) {
        db.putMeta(KEY_A11Y_CAPTURE_ENABLED, if (on) "1" else "0")
    }

    /** 免密支付商户/付款方式三层补全开关（方案 1 银行/商户通知 + 方案 2 小程序标题 + 方案 3 按需前台 App，默认开启） */
    fun isPasswordlessEnrichEnabled(): Boolean =
        (db.getMeta(KEY_PASSWORDLESS_ENRICH_ENABLED) ?: "1") == "1"

    fun setPasswordlessEnrichEnabled(on: Boolean) {
        db.putMeta(KEY_PASSWORDLESS_ENRICH_ENABLED, if (on) "1" else "0")
    }

    fun markAccessibilityConnected() {
        db.putMeta(KEY_A11Y_CONNECTED_AT, System.currentTimeMillis().toString())
    }

    fun accessibilityLastConnectedAt(): Long =
        db.getMeta(KEY_A11Y_CONNECTED_AT)?.toLongOrNull() ?: 0L

    /** 无障碍页面诊断开关（默认关闭；即便打开也绝不记录聊天页面） */
    fun isAccessibilityDiagnosticsOn(): Boolean = db.getMeta(KEY_A11Y_DIAGNOSTICS) == "1"

    fun setAccessibilityDiagnostics(on: Boolean) {
        db.putMeta(KEY_A11Y_DIAGNOSTICS, if (on) "1" else "0")
    }

    fun accessibilityLog(): List<NotificationLogEntry> =
        db.getMeta(KEY_A11Y_LOG)
            ?.split('\n')
            ?.mapNotNull { line -> parseLogLine(line) }
            ?.reversed()
            ?: emptyList()

    fun appendAccessibilityLog(entry: NotificationLogEntry) {
        val line = listOf(
            entry.timeMillis.toString(),
            entry.packageName,
            entry.title.take(60),
            entry.text.take(120),
            entry.verdict,
            entry.reason.take(80),
            entry.channelId.take(60),
        ).joinToString(LOG_SEPARATOR)
        val existing = db.getMeta(KEY_A11Y_LOG)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
        val kept = (existing + line).takeLast(MAX_LOG_ENTRIES)
        db.putMeta(KEY_A11Y_LOG, kept.joinToString("\n"))
    }

    fun clearAccessibilityLog() {
        db.putMeta(KEY_A11Y_LOG, "")
    }

    private fun parseLogLine(line: String): NotificationLogEntry? {
        val parts = line.split(LOG_SEPARATOR)
        if (parts.size < 6) return null
        return runCatching {
            NotificationLogEntry(
                timeMillis = parts[0].toLong(),
                packageName = parts[1],
                title = parts[2],
                text = parts[3],
                verdict = parts[4],
                reason = parts[5],
                // 老记录没有这一列（第 7 列是后加的），拿不到就当空
                channelId = parts.getOrNull(6).orEmpty(),
            )
        }.getOrNull()
    }

    // ---------------------------------------------------------------- 频率限制

    /**
     * 现在能不能同步。给界面用：可以据此禁用按钮、或显示「还要等 X 分钟」。
     * 真正的拦截在 [sync] 里，这里只是让界面提前知道。
     */
    /**
     * 接受「网页登录」拿到的 token，并立刻查一次卡。
     *
     * 学校 2026-10 加了两道验证（图形码 + 短信多因子），逆着接口做既脆弱又过不了验证码。
     * 所以改成：App 内嵌一个 WebView 走学校的真实登录页，用户在网页里完成所有验证，
     * 登录成功后 URL 里带着 `synjones-auth=<token>`，把它接回来即可。
     * 之后照常走我们自己的业务接口（Cookie 是全局共享的，会话直接能用）。
     *
     * @return 卡信息；null 表示 token 不可用
     */
    suspend fun acceptWebToken(newToken: String): CardInfo? = withContext(Dispatchers.IO) {
        val trimmed = newToken.trim()
        if (trimmed.isEmpty()) return@withContext null
        // 先把 WebView 的会话 cookie 接进 App 自己的 cookie 仓库，再调接口校验 token 是否真实可用
        runCatching { adoptWebCookies() }
        runCatching {
            android.util.Log.i(
                "EcardSync",
                "web login: tokenLen=${trimmed.length} cookiePresent=${!WebSessionBridge.cookieHeader.isNullOrBlank()} " +
                    "uaPresent=${!WebSessionBridge.userAgent.isNullOrBlank()}",
            )
        }
        // ⚠️ 先验证再落盘：避免无效 token 已经被存下来、界面误显示「已绑定」
        val card = runCatching { provider().queryCard(http, trimmed) }.getOrNull()
            ?: return@withContext null

        val account = ensureCampusAccount()
        token = trimmed
        cachedCard = card
        val cookie = WebSessionBridge.cookieHeader.orEmpty()
        val ua = WebSessionBridge.userAgent.orEmpty()
        // 加密落盘（token + cookie + User-Agent 一起存进 Keystore，绝不明文放 SQLite）
        val encrypted = credentials.saveWebSession(CredentialStore.WebSession(trimmed, cookie, ua))
        if (encrypted) {
            clearLegacyPlaintextWebMeta()
        }
        // 和正常登录成功走同一条落库路径：余额归账户表管，meta 写一份兼容老读取路径
        db.updateAccountBalance(account.id, card.balanceCents)
        db.putMeta(KEY_CARD_BALANCE, card.balanceCents.toString())
        // 网页登录成功 = 用户刚证明了自己是本人，退避状态直接清零
        throttle.reset()
        card
    }

    fun syncThrottleDecision(manual: Boolean = true): SyncThrottlePolicy.Decision =
        throttle.syncDecision(manual)

    fun loginThrottleDecision(): SyncThrottlePolicy.Decision = throttle.loginDecision()

    /** 被限制时给出人话说明；没被限制返回 null */
    fun throttleDescription(manual: Boolean = true): String? {
        val now = throttle.now()

        // 1. 风控冻结：学校给了明确时间，优先说这个
        throttle.blockedUntil()?.let { until ->
            if (now < until) return SyncThrottlePolicy.describeFreeze(now, until)
        }

        // 2. 同步层面的间隔（手动 60 秒 / 自动 6 小时）
        throttle.syncDecision(manual).takeIf { !it.allowed }?.let {
            return SyncThrottlePolicy.describeDecision(now, it)
        }

        // 3. 登录层面的限制（最小间隔 / 失败退避 / 每日上限）。
        //    同步必然要登录，所以这里必须一并算 ——
        //    否则界面会显示「可以同步」，点下去才被拦住（设备验证时踩到过）。
        throttle.loginDecision().takeIf { !it.allowed }?.let {
            return SyncThrottlePolicy.describeDecision(now, it)
        }

        return null
    }

    /** 解绑校园卡时清掉限制状态 */
    fun resetThrottle() = throttle.reset()

    // ---------------------------------------------------------------- 同步

    /** 取一张新的验证码图片（挂在当前会话上，学校要求验证码时才用） */
    fun fetchCaptchaImage(): ByteArray? =
        runCatching { EcardApi.fetchCaptcha(http, schoolProfile()) }.getOrNull()

    /** 登录并抓取流水；必须在 IO 线程调用（本函数自己切到 IO） */
    suspend fun sync(
        username: String,
        password: String,
        daysBack: Int = 365,
        manual: Boolean = true,
        /** 学校要求验证码时，由用户在界面上填好再重试 */
        captcha: String? = null,
    ): SyncOutcome =
        withContext(Dispatchers.IO) {
            val profile = schoolProfile()
            val now = throttle.now()

            // ⚠️ 频率限制必须在这里判断 —— 也就是**在发出任何网络请求之前**。
            //    先请求、失败了再判断「是不是太频繁」是没用的：那次访问已经被服务端算进去了，
            //    而它正是触发学校风控（账号频繁访问 → 冻结）的原因。
            val syncDecision = throttle.syncDecision(manual = manual)
            // 同上：手工填验证码的登录不受任何冷却拦住（下面还有一道 loginDecision）
            if (captcha.isNullOrBlank() && !syncDecision.allowed) {
                return@withContext SyncOutcome.blocked(
                    SyncThrottlePolicy.describeDecision(now, syncDecision),
                    cachedCard,
                )
            }

            // 网页登录已经拿到 token 时，**直接用它**，不要再走账号密码登录：
            // 学校现在要短信多因子，重新登录必然失败，永远走不到查流水那一步。
            val existingToken = token
            val loginDecision = throttle.loginDecision()
            // 带验证码的登录**不受退避限制**。
            // 退避的目的是防止无人值守的反复重试（那才是会触发学校风控的行为）；
            // 用户手工填了验证码，说明是人在主动试，拦着他没有任何意义 ——
            // 而且登录成功后 noteLoginSuccess 本来就会把退避清零。
            if (existingToken.isNullOrBlank() && captcha.isNullOrBlank() && !loginDecision.allowed) {
                val until = throttle.blockedUntil()
                val text = if (until != null && now < until) {
                    // 学校明确给了冻结时间，就说清是什么情况、还要等多久
                    SyncThrottlePolicy.describeFreeze(now, until)
                } else {
                    SyncThrottlePolicy.describeDecision(now, loginDecision)
                }
                return@withContext SyncOutcome.blocked(text, cachedCard)
            }

            val account = ensureCampusAccount()
            val api = provider()

            val freshToken = if (!existingToken.isNullOrBlank()) {
                // 复用已有的网页 token 时根本没有请求 CAS 登录，不应消耗登录限流次数
                existingToken
            } else {
                // 先记账再发请求：失败的尝试也要计入，否则限制形同虚设
                throttle.noteLoginAttempt()
                try {
                    api.login(http, username, password, captcha).also {
                        throttle.noteLoginSuccess()
                    }
                } catch (e: AuthException) {
                    // 只把「认证层面」的失败计入退避：这类才是真正会触发风控的尝试。
                    // 断网、超时之类不算，否则网络不稳的用户会被自己的退避规则锁住。
                    throttle.noteLoginFailure(e.message)
                    throw e
                }
            }
            token = freshToken
            val schoolZone = SchoolTime.zoneOf(profile.timeZoneId)
            val card: CardInfo
            val records = ArrayList<TurnoverRecord>()
            var reportedTotal = 0
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).apply { timeZone = schoolZone }
            val calendar = Calendar.getInstance(schoolZone)
            val to = fmt.format(calendar.time)
            calendar.add(Calendar.DAY_OF_YEAR, -daysBack)
            val from = fmt.format(calendar.time)
            try {
                card = api.queryCard(http, freshToken)
                var page = 1
                while (page <= MAX_PAGES) {
                    val result = api.queryTurnover(http, freshToken, from, to, page, PAGE_SIZE)
                    reportedTotal = result.total
                    records += result.records
                    if (result.records.size < PAGE_SIZE) break
                    page++
                }
            } catch (e: AuthException) {
                // 复用的 token 已经过期：立刻清掉内存与持久化里的失效 token，
                // 避免后续每次同步都死循环复用过期的 token
                if (!existingToken.isNullOrBlank()) {
                    token = null
                    clearWebCredential()
                }
                throw e
            }

            cachedCard = card
            var inserted = 0
            var paired = 0
            val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                .apply { timeZone = schoolZone }
            val stamp = SimpleDateFormat(SYNC_STAMP_PATTERN, Locale.CHINA)
                .apply { timeZone = schoolZone }
                .format(Date())

            db.inTransaction {
                // v2 起余额归账户表管；meta 仍然写一份，兼容老版本的读取路径
                db.updateAccountBalance(account.id, card.balanceCents)
                db.putMeta(KEY_CARD_BALANCE, card.balanceCents.toString())
                saveCardStatus(card)

                val insertedOrders = ArrayList<String>()
                for (record in records) {
                    val learnedMerchant = applyLearnedMerchant(record.merchant)
                    val baseCategory = resolveCategory(
                        merchant = learnedMerchant,
                        kind = record.kind,
                        payName = record.payName,
                        toAccount = record.toAccount,
                        rawMerchant = record.merchant,
                    )
                    val category = if (baseCategory == "其他" &&
                        (record.location.isNotBlank() || record.deviceName.isNotBlank())
                    ) {
                        val extraText = listOf(learnedMerchant, record.location, record.deviceName)
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                        AutoCategory.guess(extraText, record.kind, record.payName, record.toAccount)
                    } else {
                        baseCategory
                    }
                    val entry = LedgerEntry(
                        orderId = record.orderId.ifEmpty { "${record.timeText}-${record.amountCents}" },
                        timeText = record.timeText,
                        epochMillis = parseTime(record.timeText, timeFormat),
                        amountCents = record.amountCents,
                        isIncome = record.isIncome,
                        kind = record.kind,
                        merchant = learnedMerchant,
                        payName = record.payName,
                        balanceCents = record.balanceCents,
                        toAccount = record.toAccount,
                        category = category,
                        note = record.detailNote,
                        manual = false,
                        accountId = account.id,
                        source = EntrySource.SYNC,
                    )
                    if (db.insert(entry)) {
                        inserted++
                        insertedOrders += entry.orderId
                    }
                }

                // 充值很可能与微信/支付宝那边构成内部转账，插完后统一尝试配对
                for (orderId in insertedOrders) {
                    if (tryPairTransfer(orderId) != null) paired++
                }

                db.putMeta(KEY_LAST_SYNC, stamp)
                throttle.noteSyncSuccess()
            }

            SyncOutcome(
                inserted = inserted,
                total = if (reportedTotal > 0) reportedTotal else records.size,
                card = card,
                message = "抓取 $from ~ $to，服务端共 $reportedTotal 条，新增 $inserted 条" +
                    if (paired > 0) "（其中 $paired 笔识别为内部转账）" else "",
            )
        }

    /** 新增一笔手动账目 */
    fun addManualEntry(
        amountCents: Long,
        isIncome: Boolean,
        merchant: String,
        category: String,
        note: String,
        epochMillis: Long = System.currentTimeMillis(),
        accountId: String = campusAccountId(),
        tags: List<String> = emptyList(),
    ) {
        val timeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .apply { timeZone = SchoolTime.zoneOf(schoolProfile().timeZoneId) }
            .format(Date(epochMillis))
        val orderId = "manual-$epochMillis-${(0..9999).random()}"
        db.insert(
            LedgerEntry(
                orderId = orderId,
                timeText = timeText,
                epochMillis = epochMillis,
                amountCents = amountCents,
                isIncome = isIncome,
                kind = if (isIncome) "手动收入" else "手动支出",
                merchant = merchant.ifBlank { "手动记账" },
                payName = "手动记账",
                balanceCents = 0,
                toAccount = "",
                category = category,
                note = note,
                manual = true,
                accountId = accountId,
                source = EntrySource.MANUAL,
                tags = tags.map { EntryTags.normalize(it) }.filter { it.isNotEmpty() }.distinct(),
            ),
        )
        tryPairTransfer(orderId)
    }

    /** 手动记一笔「内部转账」：一次生成配对两条（转出 + 转入），自动更新双方余额且不计入收支统计 */
    fun addManualTransfer(
        fromAccountId: String,
        toAccountId: String,
        amountCents: Long,
        note: String = "",
        epochMillis: Long = System.currentTimeMillis(),
    ): String {
        require(fromAccountId != toAccountId) { "转出账户和转入账户不能相同" }
        require(amountCents > 0L) { "金额必须大于 0" }
        val fromName = db.account(fromAccountId)?.name ?: "账户"
        val toName = db.account(toAccountId)?.name ?: "账户"
        val timeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .apply { timeZone = SchoolTime.zoneOf(schoolProfile().timeZoneId) }
            .format(Date(epochMillis))
        val rand = (1000..9999).random()
        val groupId = "manual-xfer-$epochMillis-$rand"
        val outId = "manual-out-$epochMillis-$rand"
        val inId = "manual-in-$epochMillis-$rand"
        val cleanNote = note.trim()

        db.inTransaction {
            db.insert(
                LedgerEntry(
                    orderId = outId,
                    timeText = timeText,
                    epochMillis = epochMillis,
                    amountCents = amountCents,
                    isIncome = false,
                    kind = "内部转账",
                    merchant = "转出至 $toName",
                    payName = fromName,
                    balanceCents = 0,
                    toAccount = toAccountId,
                    category = "充值",
                    note = cleanNote,
                    manual = true,
                    accountId = fromAccountId,
                    source = EntrySource.MANUAL,
                    isTransfer = true,
                    transferGroupId = groupId,
                ),
            )
            db.insert(
                LedgerEntry(
                    orderId = inId,
                    timeText = timeText,
                    epochMillis = epochMillis,
                    amountCents = amountCents,
                    isIncome = true,
                    kind = "内部转账",
                    merchant = "转入自 $fromName",
                    payName = toName,
                    balanceCents = 0,
                    toAccount = fromAccountId,
                    category = "充值",
                    note = cleanNote,
                    manual = true,
                    accountId = toAccountId,
                    source = EntrySource.MANUAL,
                    isTransfer = true,
                    transferGroupId = groupId,
                ),
            )
        }
        return groupId
    }

    // ------------------------------------------------------ 外部记录（通知 / 账单导入）

    /**
     * 写入一笔来自外部渠道的记录。
     *
     * 通知监听和将来的「官方账单导入」**共用这一个入口** —— 两者只有 [source] 不同，
     * 落库、去重、内部转账配对的逻辑完全一致。这就是为账单导入预留的扩展点。
     *
     * @param orderId 去重键，由调用方生成稳定值（通知用内容指纹，导入用账单流水号）
     * @return true 表示是新记录，false 表示重复被忽略
     */
    fun addExternalEntry(
        accountId: String,
        amountCents: Long,
        isIncome: Boolean,
        merchant: String,
        category: String,
        source: EntrySource,
        epochMillis: Long,
        orderId: String,
        rawText: String = "",
        note: String = "",
        kindOverride: String? = null,
        payNameOverride: String? = null,
    ): Boolean {
        val timeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .apply { timeZone = SchoolTime.zoneOf(schoolProfile().timeZoneId) }
            .format(Date(epochMillis))
        val inserted = db.insert(
            LedgerEntry(
                orderId = orderId,
                timeText = timeText,
                epochMillis = epochMillis,
                amountCents = amountCents,
                isIncome = isIncome,
                kind = kindOverride ?: if (isIncome) "收入" else "支出",
                merchant = merchant.ifBlank { "未知商户" },
                payName = payNameOverride?.ifBlank { null } ?: merchant,
                balanceCents = 0,
                toAccount = "",
                category = category,
                note = note,
                manual = false,
                accountId = accountId,
                source = source,
                rawText = rawText,
            ),
        )
        // 很可能正是「微信/支付宝 → 校园卡充值」的一半，插完立刻尝试配对
        if (inserted) tryPairTransfer(orderId)
        return inserted
    }

    // ------------------------------------------------------ 通知监听与无障碍融合

    enum class AccessibilityRecordOutcome {
        INSERTED,
        ENRICHED,
        RECONCILED_PENDING,
        DUPLICATE,
        SKIPPED,
    }

    fun accountIdForChannel(type: AccountType): String? = when (type) {
        AccountType.WECHAT -> AccountIds.WECHAT
        AccountType.ALIPAY -> AccountIds.ALIPAY
        else -> null
    }

    /** 用户没开启这个渠道就不记账 */
    fun isChannelEnabled(type: AccountType): Boolean {
        val id = accountIdForChannel(type) ?: return false
        return db.account(id)?.enabled == true
    }

    fun setChannelEnabled(type: AccountType, enabled: Boolean): Account {
        val account = enableChannelAccount(type)
        val updated = account.copy(enabled = enabled)
        db.updateAccount(updated)
        return updated
    }

    /**
     * 无障碍支付页 / 红包页 / 转账页 / 账单详情页静默落库与融合。
     *
     * - 优先补全近 10 分钟内金额为 0 的「待确认」（如刚收到的微信红包/转账通知）；
     * - 其次与近 3 分钟内同账户、同方向、同金额的已有记录合并，补齐真实商户、分类与「付款方式」备注；
     * - 都没有匹配时再新建一条 `EntrySource.ACCESSIBILITY` 记录，并自动尝试内部转账配对。
     */
    fun recordAccessibilityPayment(
        channel: AccountType,
        pageKind: PaymentPageKind,
        amountCents: Long,
        isIncome: Boolean,
        merchant: String,
        paymentMethod: String = "",
        productName: String = "",
        orderRef: String = "",
        timeText: String = "",
        nowMillis: Long = System.currentTimeMillis(),
        rawSummary: String = "",
    ): AccessibilityRecordOutcome {
        if (amountCents <= 0L) return AccessibilityRecordOutcome.SKIPPED
        val channelAccountId = accountIdForChannel(channel) ?: return AccessibilityRecordOutcome.SKIPPED
        if (!isChannelEnabled(channel)) return AccessibilityRecordOutcome.SKIPPED
        val targetAccountId = resolvePaymentAccountId(channelAccountId, paymentMethod)

        val zone = schoolProfile().timeZoneId
        val epoch = if (timeText.isNotBlank()) {
            SchoolTime.parseWallClock(normalizeTime(timeText), zone) ?: nowMillis
        } else {
            nowMillis
        }
        val rawMerchant = merchant.trim().ifBlank {
            if (channel == AccountType.WECHAT) "微信支付" else "支付宝"
        }
        val cleanMerchant = applyLearnedMerchant(rawMerchant)
        val detailNote = formatPaymentNote(
            paymentMethod = paymentMethod,
            productName = productName,
        )

        var pairCandidateOrderId: String? = null
        val outcome = db.inTransaction {
            val platformKey = channel.name.lowercase()
            val refOrderId = if (orderRef.isNotBlank()) "a11y-ref-$platformKey-$orderRef" else null
            val billRefId = if (orderRef.isNotBlank()) "bill-$platformKey-$orderRef" else null

            // 1. 若账单详情页带官方交易单号，先查精确单号与墓碑
            if (refOrderId != null) {
                if (db.isDeleted(refOrderId) || (billRefId != null && db.isDeleted(billRefId))) {
                    return@inTransaction AccessibilityRecordOutcome.SKIPPED
                }
                val byRef = db.byOrderId(refOrderId) ?: billRefId?.let { db.byOrderId(it) }
                if (byRef != null) {
                    val upgraded = enrichExistingEntry(
                        existing = byRef,
                        merchant = cleanMerchant,
                        paymentMethod = paymentMethod,
                        productName = productName,
                    )
                    return@inTransaction if (upgraded) {
                        AccessibilityRecordOutcome.ENRICHED
                    } else {
                        AccessibilityRecordOutcome.DUPLICATE
                    }
                }
            }

            // 2. 查短时间窗内的同渠道候选记录（含已自动路由到自定义银行卡账户的同渠道记录）
            val searchWindow = if (pageKind == PaymentPageKind.BILL_DETAIL && timeText.isNotBlank()) {
                BILL_DETAIL_FUSION_WINDOW_MS
            } else {
                PENDING_FUSION_WINDOW_MS
            }
            val nearby = nearbyPaymentCandidates(channelAccountId, epoch - searchWindow, epoch + searchWindow)

            // 2a. 仅当无障碍读到「收到红包详情」或「转账详情」时，才去补全近 10 分钟内对应的 0 元「待确认」通知
            //     （普通支付成功页 PAY_SUCCESS 与发出红包 RED_PACKET_SEND 绝不劫持无关的 0 元待确认，
            //     防止把「开通自动续费」或他人红包通知改头换面，导致原支付时间与 ACCESSIBILITY 来源丢失）
            val canReconcilePending = pageKind == PaymentPageKind.RED_PACKET ||
                pageKind == PaymentPageKind.TRANSFER_DETAIL
            val pending = if (canReconcilePending) {
                nearby.firstOrNull { n ->
                    n.kind == KIND_NEEDS_REVIEW &&
                        n.amountCents == 0L &&
                        kotlin.math.abs(n.epochMillis - epoch) <= PENDING_FUSION_WINDOW_MS &&
                        pendingMatchesPageKind(n.rawText, pageKind)
                }
            } else {
                null
            }
            if (pending != null) {
                val category = resolveCategory(
                    merchant = cleanMerchant,
                    kind = "",
                    payName = paymentMethod,
                    toAccount = "",
                    rawMerchant = rawMerchant,
                ).let { guessed ->
                    if (guessed == "其他" && productName.isNotBlank()) {
                        AutoCategory.guess("$cleanMerchant $productName", "", paymentMethod, "")
                    } else {
                        guessed
                    }
                }
                db.confirmEntry(
                    orderId = pending.orderId,
                    amountCents = amountCents,
                    isIncome = isIncome,
                    kind = if (isIncome) "收入" else "支出",
                    category = category,
                    merchant = if (!isGenericMerchant(cleanMerchant)) cleanMerchant else null,
                    note = detailNote,
                    payName = paymentMethod.ifBlank { null },
                    accountId = if (targetAccountId != pending.accountId) targetAccountId else null,
                )
                if (refOrderId != null) db.markOrderHandled(refOrderId)
                pairCandidateOrderId = pending.orderId
                return@inTransaction AccessibilityRecordOutcome.RECONCILED_PENDING
            }

            // 2b. 与已有正常记录做同金额融合（通知先到/反复停留在成功页/点开账单详情）
            //     对「发出红包 / 向他人转账」这类微信本身不发通知的自主发起款项：
            //     与通知记录仍按 ±3 分钟融合，但与无障碍自身记录只按 ±10 秒防抖，避免 3 分钟内连发两笔同金额转账被误吞。
            val isSelfSend = pageKind == PaymentPageKind.RED_PACKET_SEND ||
                pageKind == PaymentPageKind.TRANSFER_SEND
            val matchWindow = if (pageKind == PaymentPageKind.BILL_DETAIL && timeText.isNotBlank()) {
                BILL_DETAIL_FUSION_WINDOW_MS
            } else {
                ACCESSIBILITY_FUSION_WINDOW_MS
            }
            val matched = nearby.firstOrNull { n ->
                val effectiveWindow = if (isSelfSend && n.source == EntrySource.ACCESSIBILITY) {
                    SELF_SEND_DEDUP_WINDOW_MS
                } else {
                    matchWindow
                }
                n.kind != KIND_NEEDS_REVIEW &&
                    n.isIncome == isIncome &&
                    n.amountCents == amountCents &&
                    kotlin.math.abs(n.epochMillis - epoch) <= effectiveWindow
            }
            if (matched != null) {
                val upgraded = enrichExistingEntry(
                    existing = matched,
                    merchant = cleanMerchant,
                    paymentMethod = paymentMethod,
                    productName = productName,
                    upgradeSourceTo = if (matched.source == EntrySource.NOTIFICATION) EntrySource.ACCESSIBILITY else null,
                )
                if (refOrderId != null) db.markOrderHandled(refOrderId)
                return@inTransaction if (upgraded) {
                    AccessibilityRecordOutcome.ENRICHED
                } else {
                    AccessibilityRecordOutcome.DUPLICATE
                }
            }

            // 3. 全新记录：静默入库
            val bucketMs = if (isSelfSend) SELF_SEND_DEDUP_WINDOW_MS else 60_000L
            val orderId = refOrderId ?: buildString {
                append("a11y-").append(platformKey).append('-')
                append(epoch / bucketMs).append('-')
                append(if (isIncome) "in" else "out").append('-')
                append(amountCents).append('-')
                append(cleanMerchant.hashCode() and 0xFFFF)
            }
            val category = resolveCategory(
                merchant = cleanMerchant,
                kind = "",
                payName = paymentMethod,
                toAccount = "",
                rawMerchant = rawMerchant,
            ).let { guessed ->
                if (guessed == "其他" && productName.isNotBlank()) {
                    AutoCategory.guess("$cleanMerchant $productName", "", paymentMethod, "")
                } else {
                    guessed
                }
            }
            val formattedTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                .apply { timeZone = SchoolTime.zoneOf(zone) }
                .format(Date(epoch))
            val inserted = db.insert(
                LedgerEntry(
                    orderId = orderId,
                    timeText = formattedTime,
                    epochMillis = epoch,
                    amountCents = amountCents,
                    isIncome = isIncome,
                    kind = if (isIncome) "收入" else "支出",
                    merchant = cleanMerchant,
                    payName = paymentMethod.ifBlank { cleanMerchant },
                    balanceCents = 0,
                    toAccount = "",
                    category = category,
                    note = detailNote,
                    manual = false,
                    accountId = targetAccountId,
                    source = EntrySource.ACCESSIBILITY,
                    rawText = rawSummary,
                ),
            )
            if (inserted) {
                pairCandidateOrderId = orderId
                AccessibilityRecordOutcome.INSERTED
            } else {
                AccessibilityRecordOutcome.DUPLICATE
            }
        }

        pairCandidateOrderId?.let { tryPairTransfer(it) }
        return outcome
    }

    /**
     * 方案 1 兜底：在 Android 14–16 微信裁剪红包/转账详情页节点树（`c=0`）读不到金额时，
     * 一旦无障碍确认用户刚刚领取了新红包或确认收了新转账，记录一条预置「收入」方向的 0 元待确认占位，
     * 避免完全漏记收入；后续可一键补金额，或在导入微信官方账单 CSV 时自动原地补全。
     *
     * 若近 10 分钟内通知监听已经建过同类待确认（如 `[微信红包]` / `[转账]`），原地升级为收入待确认而不重复插入。
     */
    fun recordAccessibilityPendingIncome(
        channel: AccountType,
        pageKind: PaymentPageKind,
        nowMillis: Long = System.currentTimeMillis(),
    ): AccessibilityRecordOutcome {
        if (pageKind != PaymentPageKind.RED_PACKET && pageKind != PaymentPageKind.TRANSFER_DETAIL) {
            return AccessibilityRecordOutcome.SKIPPED
        }
        val accountId = accountIdForChannel(channel) ?: return AccessibilityRecordOutcome.SKIPPED
        if (!isChannelEnabled(channel)) return AccessibilityRecordOutcome.SKIPPED

        val defaultMerchant = if (pageKind == PaymentPageKind.RED_PACKET) "收到微信红包" else "收到微信转账"
        val hintNote = "微信屏蔽详情页金额，点此补金额或导入微信账单自动补全"
        val rawMarker = if (pageKind == PaymentPageKind.RED_PACKET) {
            "[微信红包] 已检测到领取新红包（详情页金额被系统隐私保护）"
        } else {
            "[转账] 已检测到确认收款（详情页金额被系统隐私保护）"
        }
        val zone = schoolProfile().timeZoneId

        return db.inTransaction {
            val nearby = db.entriesForAccountBetween(
                accountId,
                nowMillis - PENDING_FUSION_WINDOW_MS,
                nowMillis + 60_000L,
            )

            // 1. 近 3 分钟内若已通过其他路径记下明确金额的同类收入，绝不再建 0 元占位
            val alreadyRecordedIncome = nearby.any { n ->
                n.kind != KIND_NEEDS_REVIEW &&
                    n.isIncome &&
                    n.amountCents > 0L &&
                    kotlin.math.abs(n.epochMillis - nowMillis) <= ACCESSIBILITY_FUSION_WINDOW_MS &&
                    pendingMatchesPageKind("${n.merchant} ${n.rawText}", pageKind)
            }
            if (alreadyRecordedIncome) {
                return@inTransaction AccessibilityRecordOutcome.DUPLICATE
            }

            // 2. 近 10 分钟内若已有同类 0 元待确认（如聊天通知 [微信红包]/[转账] 先建的），原地升级不重复插入
            val existingPending = nearby.firstOrNull { n ->
                n.kind == KIND_NEEDS_REVIEW &&
                    n.amountCents == 0L &&
                    pendingMatchesPageKind("${n.merchant} ${n.rawText}", pageKind)
            }
            if (existingPending != null) {
                val upgradedMerchant = if (isGenericMerchant(existingPending.merchant)) defaultMerchant else null
                if (!existingPending.isIncome || upgradedMerchant != null) {
                    db.upgradePendingIncome(
                        orderId = existingPending.orderId,
                        merchant = upgradedMerchant,
                        note = existingPending.note.ifBlank { hintNote },
                    )
                    return@inTransaction AccessibilityRecordOutcome.ENRICHED
                }
                return@inTransaction AccessibilityRecordOutcome.DUPLICATE
            }

            // 3. 全新待确认收入占位（按 30 秒分桶避免短时间内重复写入）
            val platformKey = channel.name.lowercase()
            val kindTag = if (pageKind == PaymentPageKind.RED_PACKET) "rp" else "tr"
            val orderId = "a11y-pending-$platformKey-$kindTag-${nowMillis / 30_000L}"
            val formattedTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                .apply { timeZone = SchoolTime.zoneOf(zone) }
                .format(Date(nowMillis))
            val inserted = db.insert(
                LedgerEntry(
                    orderId = orderId,
                    timeText = formattedTime,
                    epochMillis = nowMillis,
                    amountCents = 0L,
                    isIncome = true,
                    kind = KIND_NEEDS_REVIEW,
                    merchant = defaultMerchant,
                    payName = "零钱",
                    balanceCents = 0L,
                    toAccount = "",
                    category = "其他",
                    note = hintNote,
                    manual = false,
                    accountId = accountId,
                    source = EntrySource.ACCESSIBILITY,
                    rawText = rawMarker,
                ),
            )
            if (inserted) AccessibilityRecordOutcome.INSERTED else AccessibilityRecordOutcome.DUPLICATE
        }
    }

    /**
     * 原地把更丰富的详情（商户名 / 付款方式备注 / 商品说明 / 自动分类 / 来源）回填到已有记录上。
     * 原则：绝不覆盖用户已经改成非泛称的商户名，也绝不覆盖非「其他」的分类。
     */
    internal fun enrichExistingEntry(
        existing: LedgerEntry,
        merchant: String = "",
        paymentMethod: String = "",
        productName: String = "",
        extraNote: String = "",
        kindHint: String = "",
        upgradeSourceTo: EntrySource? = null,
    ): Boolean {
        val incomingMerchant = applyLearnedMerchant(merchant.trim())
        val newMerchant = if (isGenericMerchant(existing.merchant) &&
            !isGenericMerchant(incomingMerchant)
        ) {
            incomingMerchant
        } else {
            null
        }
        val effectiveMerchant = newMerchant ?: existing.merchant

        val cleanMethod = paymentMethod.trim()
        val newPayName = if (cleanMethod.isNotBlank() &&
            (existing.payName.isBlank() || isGenericMerchant(existing.payName) || existing.payName == existing.merchant)
        ) {
            cleanMethod
        } else {
            null
        }

        val incomingNote = formatPaymentNote(cleanMethod, productName, extraNote)
        val mergedNote = mergeNotes(existing.note, incomingNote)
        val newNote = if (mergedNote != existing.note) mergedNote else null

        val newCategory = if (existing.category.isBlank() || existing.category == "其他") {
            val guessed = resolveCategory(
                merchant = effectiveMerchant,
                kind = kindHint,
                payName = cleanMethod,
                toAccount = existing.toAccount,
                rawMerchant = merchant.trim(),
            ).let { base ->
                if (base == "其他" && productName.isNotBlank()) {
                    AutoCategory.guess("$effectiveMerchant $productName", kindHint, cleanMethod, existing.toAccount)
                } else {
                    base
                }
            }
            if (guessed != "其他" && guessed != existing.category) guessed else null
        } else {
            null
        }

        val routedAccountId = if (cleanMethod.isNotBlank() &&
            (existing.accountId == AccountIds.WECHAT || existing.accountId == AccountIds.ALIPAY)
        ) {
            resolvePaymentAccountId(existing.accountId, cleanMethod).takeIf { it != existing.accountId }
        } else {
            null
        }

        val hasDetailUpgrade = newMerchant != null ||
            newPayName != null ||
            newNote != null ||
            newCategory != null ||
            routedAccountId != null
        val newSource = if (hasDetailUpgrade && upgradeSourceTo != null && upgradeSourceTo != existing.source) {
            upgradeSourceTo
        } else {
            null
        }
        if (!hasDetailUpgrade && newSource == null) {
            return false
        }
        db.enrichEntry(
            orderId = existing.orderId,
            merchant = newMerchant,
            payName = newPayName,
            category = newCategory,
            note = newNote,
            source = newSource,
            accountId = routedAccountId,
        )
        return true
    }

    /**
     * 跨账户查同一笔微信/支付宝支付在短时间窗内的候选记录：
     * 既查原微信/支付宝账户，也查所有已启用的自定义银行卡账户里的非手动同渠道记录，
     * 确保「无障碍先记入银行卡账户、1 秒后通知再按默认微信账户到达」不会重复入账。
     */
    private fun nearbyPaymentCandidates(
        channelAccountId: String,
        fromMillis: Long,
        toMillis: Long,
    ): List<LedgerEntry> {
        val otherIds = db.accounts()
            .filter { it.enabled && it.type == AccountType.OTHER }
            .map { it.id }
        val base = db.entriesForAccountBetween(channelAccountId, fromMillis, toMillis)
        if (otherIds.isEmpty()) return base
        val channelTag = if (channelAccountId == AccountIds.WECHAT) "wechat" else "alipay"
        val fromOther = otherIds.flatMap { aid ->
            db.entriesForAccountBetween(aid, fromMillis, toMillis)
        }.filter { entry ->
            entry.source != EntrySource.MANUAL &&
                entry.source != EntrySource.SYNC &&
                belongsToChannelOrUnknown(entry, channelTag)
        }
        return base + fromOther
    }

    private fun belongsToChannelOrUnknown(entry: LedgerEntry, channelTag: String): Boolean {
        val otherTag = if (channelTag == "wechat") "alipay" else "wechat"
        val oid = entry.orderId.lowercase()
        if (channelTag in oid) return true
        if (otherTag in oid) return false
        val raw = entry.rawText
        if (channelTag == "wechat" && raw.contains("支付宝")) return false
        if (channelTag == "alipay" && raw.contains("微信")) return false
        return true
    }

    /**
     * 方案 1 事后回填：当银行 App / 银行短信或商户精确金额通知比微信/支付宝晚到几秒时，
     * 在 ±35 秒内查找同金额同方向的已有微信/支付宝记录，原地补齐商户名、自动分类与银行卡付款方式，
     * 绝不新建独立记录。
     */
    fun enrichRecentPaymentFromExternalClue(
        amountCents: Long,
        isIncome: Boolean,
        merchant: String,
        paymentMethod: String = "",
        channelHint: AccountType? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (amountCents <= 0L) return false
        if (merchant.isBlank() && paymentMethod.isBlank()) return false

        val targetChannels = if (channelHint != null) {
            listOf(channelHint)
        } else {
            listOf(AccountType.WECHAT, AccountType.ALIPAY)
        }
        val accountIds = targetChannels
            .filter { isChannelEnabled(it) }
            .mapNotNull { accountIdForChannel(it) }
        if (accountIds.isEmpty()) return false

        return db.inTransaction {
            val candidates = accountIds.flatMap { aid ->
                nearbyPaymentCandidates(
                    aid,
                    nowMillis - EXTERNAL_CLUE_RETROACTIVE_WINDOW_MS,
                    nowMillis + EXTERNAL_CLUE_RETROACTIVE_WINDOW_MS,
                )
            }.distinctBy { it.orderId }.filter { n ->
                (n.source == EntrySource.NOTIFICATION || n.source == EntrySource.ACCESSIBILITY) &&
                    n.kind != KIND_NEEDS_REVIEW &&
                    n.isIncome == isIncome &&
                    n.amountCents == amountCents
            }.sortedBy { kotlin.math.abs(it.epochMillis - nowMillis) }

            for (candidate in candidates) {
                val upgraded = enrichExistingEntry(
                    existing = candidate,
                    merchant = merchant,
                    paymentMethod = paymentMethod,
                )
                if (upgraded) return@inTransaction true
            }
            false
        }
    }

    /**
     * 通知监听落库。
     *
     * **识别不出来的通知不丢弃**：以金额 0、类型「待确认」存下来，原文放进 rawText，
     * 用户可以在列表里看到并手动补全。宁可多一条待办，也不要静默丢账。
     * 若无障碍支付页在近 3 分钟内已经抢先记下了同一笔，则只做详情融合，不插重复记录。
     */
    fun addNotificationEntry(
        channel: AccountType,
        amountCents: Long,
        isIncome: Boolean,
        merchant: String,
        epochMillis: Long,
        orderId: String,
        rawText: String,
        needsReview: Boolean,
        note: String = "",
        paymentMethod: String = "",
        isFromMergedSummary: Boolean = false,
        mergedOccurrenceIndex: Int = 0,
    ): Boolean {
        val channelAccountId = accountIdForChannel(channel) ?: return false
        // 双保险：服务层已经判断过一次，这里再挡一道，
        // 保证「渠道没开启就不会有任何调用路径能写进账本」
        if (!isChannelEnabled(channel)) return false

        // 0 元待确认通知防重：若近 10 分钟内无障碍或前一条通知已建过同类（红包/转账）待确认，不再重复插入
        if (needsReview && amountCents == 0L) {
            val kindHint = when {
                rawText.contains("红包") -> PaymentPageKind.RED_PACKET
                rawText.contains("转账") || rawText.contains("收款") -> PaymentPageKind.TRANSFER_DETAIL
                else -> null
            }
            if (kindHint != null) {
                val nearbyPending = db.entriesForAccountBetween(
                    channelAccountId,
                    epochMillis - PENDING_FUSION_WINDOW_MS,
                    epochMillis + 60_000L,
                )
                val duplicatePending = nearbyPending.any { n ->
                    n.kind == KIND_NEEDS_REVIEW &&
                        n.amountCents == 0L &&
                        pendingMatchesPageKind("${n.merchant} ${n.rawText}", kindHint)
                }
                if (duplicatePending) return false
            }
        }

        // 实时防重与融合（跨微信/支付宝与自定义银行卡账户防重）：
        if (!needsReview && amountCents > 0L) {
            val lookupWindow = if (isFromMergedSummary) {
                MERGED_NOTIF_DEDUP_WINDOW_MS
            } else {
                ACCESSIBILITY_FUSION_WINDOW_MS
            }
            val nearby = nearbyPaymentCandidates(
                channelAccountId,
                epochMillis - lookupWindow,
                epochMillis + ACCESSIBILITY_FUSION_WINDOW_MS,
            )
            val alreadyCapturedByA11y = nearby.firstOrNull { n ->
                n.source == EntrySource.ACCESSIBILITY &&
                    n.kind != KIND_NEEDS_REVIEW &&
                    n.isIncome == isIncome &&
                    n.amountCents == amountCents &&
                    kotlin.math.abs(n.epochMillis - epochMillis) <= ACCESSIBILITY_FUSION_WINDOW_MS
            }
            if (alreadyCapturedByA11y != null) {
                enrichExistingEntry(
                    existing = alreadyCapturedByA11y,
                    merchant = merchant,
                    paymentMethod = paymentMethod,
                    extraNote = note,
                )
                return false
            }

            if (isFromMergedSummary) {
                val recentSameAuto = nearby.filter { n ->
                    (n.source == EntrySource.NOTIFICATION || n.source == EntrySource.ACCESSIBILITY) &&
                        n.kind != KIND_NEEDS_REVIEW &&
                        n.isIncome == isIncome &&
                        n.amountCents == amountCents
                }
                if (recentSameAuto.size >= mergedOccurrenceIndex + 1) {
                    val closest = recentSameAuto.minByOrNull { kotlin.math.abs(it.epochMillis - epochMillis) }
                    if (closest != null && kotlin.math.abs(closest.epochMillis - epochMillis) <= EXTERNAL_CLUE_RETROACTIVE_WINDOW_MS) {
                        enrichExistingEntry(
                            existing = closest,
                            merchant = merchant,
                            paymentMethod = paymentMethod,
                            extraNote = note,
                        )
                    }
                    return false
                }
            } else {
                val exactBounce = nearby.firstOrNull { n ->
                    n.source == EntrySource.NOTIFICATION &&
                        n.kind != KIND_NEEDS_REVIEW &&
                        n.isIncome == isIncome &&
                        n.amountCents == amountCents &&
                        n.rawText == rawText &&
                        kotlin.math.abs(n.epochMillis - epochMillis) <= NOTIF_BOUNCE_WINDOW_MS
                }
                if (exactBounce != null) {
                    enrichExistingEntry(
                        existing = exactBounce,
                        merchant = merchant,
                        paymentMethod = paymentMethod,
                        extraNote = note,
                    )
                    return false
                }
            }
        }

        val learnedMerchant = if (needsReview) merchant else applyLearnedMerchant(merchant)
        val combinedNote = mergeNotes(
            note,
            formatPaymentNote(paymentMethod = paymentMethod),
        )
        val category = if (needsReview) {
            "其他"
        } else {
            resolveCategory(
                merchant = learnedMerchant,
                kind = "",
                payName = paymentMethod.ifBlank { learnedMerchant },
                toAccount = "",
                rawMerchant = merchant,
            )
        }
        val targetAccountId = if (needsReview) {
            channelAccountId
        } else {
            resolvePaymentAccountId(channelAccountId, paymentMethod)
        }
        return addExternalEntry(
            accountId = targetAccountId,
            amountCents = amountCents,
            isIncome = isIncome,
            merchant = learnedMerchant,
            category = category,
            source = EntrySource.NOTIFICATION,
            epochMillis = epochMillis,
            orderId = orderId,
            rawText = rawText,
            note = combinedNote,
            kindOverride = if (needsReview) KIND_NEEDS_REVIEW else null,
            payNameOverride = paymentMethod.ifBlank { null },
        )
    }

    private fun parseTime(text: String, format: SimpleDateFormat): Long =
        runCatching { format.parse(text)?.time ?: 0L }.getOrDefault(0L)

    // ---------------------------------------------------------------- 多模型 AI 助手配置（按服务商隔离 BYOK）

    fun hasGeminiApiKey(providerId: String = geminiProviderId()): Boolean =
        credentials.hasAiApiKey(providerId)

    fun loadGeminiApiKey(providerId: String = geminiProviderId()): String? =
        credentials.loadAiApiKey(providerId)

    fun maskedGeminiApiKey(providerId: String = geminiProviderId()): String =
        GeminiClient.maskApiKey(credentials.loadAiApiKey(providerId))

    fun saveGeminiApiKey(apiKey: String, providerId: String = geminiProviderId()): Boolean =
        credentials.saveAiApiKey(providerId, apiKey)

    fun clearGeminiApiKey(providerId: String = geminiProviderId()) {
        credentials.clearAiApiKey(providerId)
    }

    fun configuredAiProviders(): Set<String> =
        credentials.configuredAiProviders(GeminiClient.PROVIDER_PRESETS.map { it.id })

    fun geminiProviderId(): String =
        db.getMeta(KEY_GEMINI_PROVIDER_ID)?.trim()?.takeIf { it.isNotEmpty() }
            ?: GeminiClient.DEFAULT_PROVIDER_ID

    fun setGeminiProviderId(providerId: String) {
        val clean = providerId.trim().ifEmpty { GeminiClient.DEFAULT_PROVIDER_ID }
        db.putMeta(KEY_GEMINI_PROVIDER_ID, clean)
    }

    fun geminiProtocol(): GeminiClient.ApiProtocol =
        GeminiClient.ApiProtocol.byName(db.getMeta(KEY_GEMINI_PROTOCOL))

    fun setGeminiProtocol(protocol: GeminiClient.ApiProtocol) {
        db.putMeta(KEY_GEMINI_PROTOCOL, protocol.name)
    }

    fun geminiModel(): String =
        db.getMeta(KEY_GEMINI_MODEL)?.trim()?.takeIf { it.isNotEmpty() } ?: GeminiClient.DEFAULT_MODEL

    fun setGeminiModel(model: String) {
        val clean = model.trim().ifEmpty { GeminiClient.DEFAULT_MODEL }
        db.putMeta(KEY_GEMINI_MODEL, clean)
    }

    fun geminiBaseUrl(): String {
        val protocol = geminiProtocol()
        return GeminiClient.normalizeBaseUrl(db.getMeta(KEY_GEMINI_BASE_URL), protocol)
            ?: GeminiClient.presetById(geminiProviderId()).baseUrl
    }

    fun setGeminiBaseUrl(
        rawUrl: String,
        protocol: GeminiClient.ApiProtocol = geminiProtocol(),
    ): Boolean {
        val normalized = GeminiClient.normalizeBaseUrl(rawUrl, protocol) ?: return false
        db.putMeta(KEY_GEMINI_BASE_URL, normalized)
        return true
    }

    companion object {
        private const val PAGE_SIZE = 100
        private const val MAX_PAGES = 30
        private const val KEY_LAST_SYNC = "last_sync"
        private const val KEY_CARD_BALANCE = "card_balance_cents"
        private const val SYNC_STAMP_PATTERN = "yyyy-MM-dd HH:mm"

        /** 全量重扫配对时最多看多少条 */
        private const val MAX_SCAN = 5000

        /** 账单导入时判断「这笔通知已经抓到了」的时间窗口 */
        private const val NOTIFICATION_MATCH_WINDOW_MS = 2 * 60 * 60 * 1000L
        /** 退款类通知常见凌晨批处理延迟到达，账单导入去重窗口放宽至 24 小时 */
        private const val REFUND_MATCH_WINDOW_MS = 24 * 60 * 60 * 1000L
        private val SERVICE_FEE_RE = Regex("""服务费\s*[¥￥]?\s*(\d+(?:\.\d{1,2})?)""")
        /** 通知与无障碍支付成功页实时融合的时间窗口（±3 分钟） */
        private const val ACCESSIBILITY_FUSION_WINDOW_MS = 3 * 60 * 1000L
        /** 微信发红包/发转账自主记账与自身记录的防抖窗口（10 秒，避免连发两笔同金额被 3 分钟窗口吞掉） */
        private const val SELF_SEND_DEDUP_WINDOW_MS = 10_000L
        /** 银行/商户外部通知事后回填已有微信/支付宝记录的时间窗口（±35 秒） */
        private const val EXTERNAL_CLUE_RETROACTIVE_WINDOW_MS = 35_000L
        /** 合并通知（[N条] 挂在通知栏跨分钟刷新）的防重窗口（15 分钟） */
        private const val MERGED_NOTIF_DEDUP_WINDOW_MS = 15 * 60 * 1000L
        /** 单条完全相同通知跨整分钟边界重投的防抖窗口（15 秒） */
        private const val NOTIF_BOUNCE_WINDOW_MS = 15_000L
        /** 无障碍红包/转账详情页补全待确认通知的时间窗口（±10 分钟） */
        private const val PENDING_FUSION_WINDOW_MS = 10 * 60 * 1000L
        /** 打开账单详情页补全历史/近期记录的时间窗口（±10 分钟，账单详情自带精确支付时间） */
        private const val BILL_DETAIL_FUSION_WINDOW_MS = 10 * 60 * 1000L

        private const val KEY_SCHOOL_ID = "school_id"
        private const val ACCOUNT_MATCH_RULE_PREFIX = "account_match_rule:"
        private const val KEY_CUSTOM_SCHOOLS = "custom_schools"
        private const val KEY_CARD_STATUS = "card_status_summary"
        private const val MAX_CUSTOM_SCHOOLS = 30
        private const val KEY_BIND_SKIPPED = "campus_bind_skipped"
        private const val KEY_SESSION_UNLOCKED = "local_session_unlocked"
        private const val KEY_PERMISSIONS_DONE = "permissions_onboarded"
        private const val KEY_NOTIF_SENDERS = "notif_senders"
        /** 网页登录的旧明文键（仅用于一次性迁入 Keystore 加密存储后擦除） */
        private const val KEY_WEB_TOKEN = "web_campus_token"
        private const val KEY_WEB_COOKIE = "web_campus_cookie"
        private const val KEY_WEB_UA = "web_campus_ua"
        private const val KEY_NOTIF_CHANNELS = "notif_channels"
        private const val KEY_DAILY_BUDGET = "daily_budget_cents"
        private const val KEY_MONTHLY_BUDGET = "monthly_budget_cents"
        private const val KEY_BUDGET_PERIOD = "budget_period"
        private const val KEY_BUDGET_ENABLED = "daily_budget_enabled"
        private const val KEY_MERCHANT_CAT_RULES = "merchant_category_rules"
        private const val KEY_MERCHANT_ALIAS_RULES = "merchant_alias_rules"
        private const val KEY_CUSTOM_CATEGORIES = "custom_categories"
        private const val KEY_USER_TAGS = "user_tags"
        private const val MAX_LEARNED_RULES = 200
        private const val MAX_CUSTOM_CATEGORIES = 60
        private const val MAX_USER_TAGS = 60
        private const val KEY_LISTENER_CONNECTED_AT = "listener_connected_at"
        private const val KEY_A11Y_CAPTURE_ENABLED = "a11y_capture_enabled"
        private const val KEY_PASSWORDLESS_ENRICH_ENABLED = "passwordless_enrich_enabled"
        private const val KEY_A11Y_CONNECTED_AT = "a11y_connected_at"
        private const val KEY_A11Y_DIAGNOSTICS = "a11y_diagnostics"
        private const val KEY_A11Y_LOG = "a11y_diag_log"
        private const val KEY_HERO_IMAGES = "hero_images"
        private const val KEY_THEME_ACCENT = "theme_accent"
        private const val KEY_THEME_BASE = "theme_base"
        private const val KEY_BALANCE_HIDDEN = "balance_hidden"
        private const val KEY_AVATAR = "avatar_ref"
        private const val KEY_GEMINI_PROVIDER_ID = "gemini_provider_id"
        private const val KEY_GEMINI_PROTOCOL = "gemini_protocol"
        private const val KEY_GEMINI_MODEL = "gemini_model"
        private const val KEY_GEMINI_BASE_URL = "gemini_base_url"

        /** 预置的两张风景图（打包在 assets 里） */
        val DEFAULT_HERO_IMAGES = listOf("asset:aiwan1.jpg", "asset:yuelu1.jpg")
        /** 预置的 Gemini 极光星云矢量头图（程序化绘制，零图片体积） */
        const val GEMINI_HERO_IMAGE = "brand:gemini"
        /** 历史版本持久化过的静态图引用，保留用于无缝兼容映射 */
        const val LEGACY_GEMINI_HERO_IMAGE = "asset:gemini_aurora.jpg"
        private const val KEY_NOTIF_DIAGNOSTICS = "notif_diagnostics"
        private const val KEY_NOTIF_LOG = "notif_diag_log"

        private val GENERIC_MERCHANTS = setOf(
            "", "微信支付", "支付宝", "未知商户", "待确认", "商户消费",
            "扫二维码付款", "微信转账", "支付宝消费", "收到转账", "转出转账",
        )

        /** 判断是否为缺少真实店名的泛称（可被无障碍或官方账单安全升级覆盖） */
        fun isGenericMerchant(merchant: String): Boolean = merchant.trim() in GENERIC_MERCHANTS

        /** 把付款方式、商品说明等拼成干净可读的备注文本 */
        fun formatPaymentNote(
            paymentMethod: String = "",
            productName: String = "",
            extraNote: String = "",
        ): String {
            val parts = ArrayList<String>(3)
            val prod = productName.trim()
            if (prod.isNotEmpty() && prod != "/" && prod != "-") {
                parts += prod
            }
            val method = paymentMethod.trim()
            if (method.isNotEmpty() && method != "/" && method != "-") {
                parts += if (method.startsWith("付款方式：") || method.startsWith("支付方式：")) {
                    method
                } else {
                    "付款方式：$method"
                }
            }
            val extra = extraNote.trim()
            if (extra.isNotEmpty() && extra != "/" && extra != "-" && parts.none { it.contains(extra) }) {
                parts += extra
            }
            return parts.joinToString(" · ")
        }

        /** 合并已有备注与新补全的备注，避免重复拼接；更具体的付款方式（如带尾号）会原地升级替换短版本 */
        fun mergeNotes(existing: String, incoming: String): String {
            val old = existing.trim()
            val add = incoming.trim()
            if (add.isEmpty()) return old
            if (old.isEmpty()) return add
            val existingParts = old.split(" · ").map { it.trim() }.filter { it.isNotEmpty() }
            val newParts = add.split(" · ").map { it.trim() }.filter { it.isNotEmpty() }
            val merged = ArrayList(existingParts)
            for (p in newParts) {
                if (merged.any { it == p || it.contains(p) }) continue
                val upgradeIdx = merged.indexOfFirst { oldPart ->
                    p.contains(oldPart) ||
                        (isPaymentMethodPart(p) && isPaymentMethodPart(oldPart) && p.length > oldPart.length)
                }
                if (upgradeIdx >= 0) {
                    merged[upgradeIdx] = p
                } else {
                    merged += p
                }
            }
            return merged.joinToString(" · ")
        }

        private fun isPaymentMethodPart(part: String): Boolean =
            part.startsWith("付款方式：") || part.startsWith("支付方式：")

        private fun pendingMatchesPageKind(rawText: String, pageKind: PaymentPageKind): Boolean {
            val raw = rawText.trim()
            return when (pageKind) {
                PaymentPageKind.RED_PACKET -> raw.contains("红包")
                PaymentPageKind.TRANSFER_DETAIL -> raw.contains("转账") || raw.contains("收款")
                else -> false
            }
        }

        /** 诊断记录里的字段分隔符：用一个正常文本里不会出现的控制字符 */
        private const val LOG_SEPARATOR = "\u0001"
        private const val MAX_LOG_ENTRIES = 30

        /** 通知里没能识别出金额/方向时，用这个 kind 标出来，界面上会显示「待确认」 */
        const val KIND_NEEDS_REVIEW = "待确认"

        /** 自动同步间隔：超过这么多小时没同步过，进入 App 就自动拉一次 */
        const val AUTO_SYNC_INTERVAL_HOURS = 6

        /**
         * 解析 WebView Cookie 请求头（`k1=v1; k2=v2`）为键值对列表。
         * 与 Set-Cookie 响应头不同，这里按 `;` 分割而不是调用 HttpCookie.parse。
         */
        internal fun parseCookiePairs(cookieHeader: String): List<Pair<String, String>> =
            cookieHeader.split(';')
                .mapNotNull { part ->
                    val trimmed = part.trim()
                    val eq = trimmed.indexOf('=')
                    if (eq <= 0) return@mapNotNull null
                    val name = trimmed.substring(0, eq).trim()
                    val value = trimmed.substring(eq + 1).trim()
                    if (name.isEmpty()) null else name to value
                }

        /**
         * 进入 App 时是否需要自动同步。纯函数，便于单测。
         *  - 从未同步过 → true
         *  - 上次同步时间在未来（设备时钟回拨）→ true
         *  - 距上次同步达到阈值 → true
         */
        fun shouldAutoSync(
            lastSyncMillis: Long?,
            nowMillis: Long,
            thresholdHours: Int = AUTO_SYNC_INTERVAL_HOURS,
        ): Boolean {
            if (lastSyncMillis == null) return true
            val elapsed = nowMillis - lastSyncMillis
            return elapsed < 0 || elapsed >= thresholdHours * 3_600_000L
        }

        /**
         * 校园卡智能增量同步窗口（天数）：
         *  - 首次从未同步过 → 拉近 365 天建立完整历史；
         *  - 已有历史同步记录 → 按距上次同步的天数 + 7 天缓冲（限制在 14~90 天），
         *    避免每次 6 小时自动同步都翻全年分页请求，既更快又对学校风控更友好。
         */
        fun recommendedSyncDays(lastSyncMillis: Long?, nowMillis: Long): Int {
            if (lastSyncMillis == null) return 365
            val elapsedMs = nowMillis - lastSyncMillis
            if (elapsedMs < 0L) return 30
            val elapsedDays = (elapsedMs / 86_400_000L).toInt()
            return (elapsedDays + 7).coerceIn(14, 90)
        }
    }
}
