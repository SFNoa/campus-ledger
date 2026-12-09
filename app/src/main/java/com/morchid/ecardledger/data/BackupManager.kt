package com.morchid.ecardledger.data

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 纯离线数据导出与加密全量备份引擎。
 *
 * 两大能力：
 *  1. **标准 UTF-8 BOM CSV 账单导出**：Excel / WPS / Numbers 直接双击打开无中文乱码，
 *     完整包含账户、方向、金额、一二级分类、商户、#标签、付款方式、备注、内部转账与来源。
 *  2. **口令加密全量备份 / 恢复**（PBKDF2-HMAC-SHA256 + AES-256-GCM）：
 *     - 备份账户、全量流水（含标签/转账关联/备注）、删除墓碑与白名单偏好设置；
 *     - **严格不导出**本机密码哈希、校园卡登录密码、网页 Cookie/Token、通知/无障碍诊断日志，
 *       既保证换机无缝迁移，又守住隐私安全边界。
 */
object BackupManager {

    const val BACKUP_FORMAT = "ecardledger-backup"
    const val BACKUP_VERSION = 1
    const val MIN_PASSWORD_LENGTH = 4

    private const val KDF_ALGO = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val AAD_STRING = "ecardledger-backup-v1"

    enum class RestoreMode {
        /** 合并恢复：保留当前账目与账户，补充缺失记录并合并规则/标签/分类 */
        MERGE,

        /** 覆盖恢复：清空当前账目与账户后完整还原备份内容（不动本机登录账号） */
        REPLACE,
    }

    data class BackupSnapshot(
        val exportedAt: Long,
        val accounts: List<Account>,
        val entries: List<LedgerEntry>,
        val deletedOrders: List<Pair<String, Long>>,
        val preferences: Map<String, String>,
    )

    data class RestoreSummary(
        val mode: RestoreMode,
        val accountsRestored: Int,
        val entriesInserted: Int,
        val entriesSkipped: Int,
        val preferencesRestored: Int,
        val exportedAt: Long,
    )

    class BackupException(message: String) : Exception(message)

    /** 允许进入备份的非敏感偏好键白名单（绝不包含密码/Cookie/Token/诊断原文） */
    private val SAFE_META_KEYS = setOf(
        "school_id",
        "custom_schools",
        "custom_categories",
        "user_tags",
        "merchant_category_rules",
        "merchant_alias_rules",
        "daily_budget_cents",
        "daily_budget_enabled",
        "budget_period",
        "monthly_budget_cents",
        "theme_accent",
        "theme_base",
        "balance_hidden",
        "notif_senders",
        "notif_channels",
        "a11y_capture_enabled",
        "passwordless_enrich_enabled",
    )

    /** 过滤出允许备份的安全 meta 键值对 */
    fun filterSafePreferences(allMeta: Map<String, String>): Map<String, String> =
        allMeta.filterKeys { key ->
            key in SAFE_META_KEYS ||
                key.startsWith("balance_snapshot_at:") ||
                key.startsWith("account_match_rule:")
        }

    // ------------------------------------------------------------ CSV 导出

    /**
     * 导出标准 UTF-8 BOM CSV 字节（可直接写入 SAF OutputStream）。
     */
    fun exportCsvBytes(
        entries: List<LedgerEntry>,
        accounts: List<Account>,
    ): ByteArray = exportCsvText(entries, accounts).toByteArray(Charsets.UTF_8)

    fun exportCsvText(
        entries: List<LedgerEntry>,
        accounts: List<Account>,
    ): String {
        val accountNames = accounts.associate { it.id to it.name }
        val sb = StringBuilder(entries.size * 96 + 128)
        // UTF-8 BOM：让 Windows Excel / WPS 直接识别 UTF-8，避免中文乱码
        sb.append('\uFEFF')
        sb.appendLine(
            listOf(
                "时间",
                "账户",
                "方向",
                "金额(元)",
                "一级分类",
                "二级分类",
                "商户",
                "标签",
                "付款方式",
                "备注",
                "是否内部转账",
                "来源",
                "交易单号",
            ).joinToString(",") { csvEscape(it) },
        )
        for (e in entries) {
            val accName = accountNames[e.accountId] ?: e.accountId
            val direction = when {
                e.kind == LedgerRepository.KIND_NEEDS_REVIEW -> "待确认"
                e.isTransfer -> if (e.isIncome) "转入" else "转出"
                e.isIncome -> "收入"
                else -> "支出"
            }
            val amount = String.format(Locale.US, "%.2f", e.amountCents / 100.0)
            val topCat = AutoCategory.topLevel(e.category)
            val subCat = AutoCategory.subLevel(e.category)
            val tagStr = e.tags.joinToString(" ") { "#$it" }
            val sourceLabel = when (e.source) {
                EntrySource.SYNC -> "校园卡同步"
                EntrySource.NOTIFICATION -> "通知记账"
                EntrySource.ACCESSIBILITY -> "支付页记账"
                EntrySource.IMPORT -> "账单导入"
                EntrySource.MANUAL -> "手动记账"
            }
            val row = listOf(
                e.timeText,
                accName,
                direction,
                amount,
                topCat,
                subCat,
                e.merchant,
                tagStr,
                e.payName,
                e.note,
                if (e.isTransfer) "是" else "否",
                sourceLabel,
                e.orderId,
            )
            sb.appendLine(row.joinToString(",") { csvEscape(it) })
        }
        return sb.toString()
    }

    internal fun csvEscape(raw: String): String {
        val needsQuote = raw.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) {
            '"' + raw.replace("\"", "\"\"") + '"'
        } else {
            raw
        }
    }

    // ------------------------------------------------------------ 加密全量备份

    fun validateBackupPassword(password: String): String? {
        if (password.length < MIN_PASSWORD_LENGTH) {
            return "备份密码至少需要 $MIN_PASSWORD_LENGTH 位"
        }
        return null
    }

    /**
     * 把完整快照序列化并用口令 AES-256-GCM 加密，返回可保存为 `.ecardbak` 文件的 UTF-8 JSON 字节。
     */
    fun encryptSnapshot(
        snapshot: BackupSnapshot,
        password: String,
        iterations: Int = KDF_ITERATIONS,
    ): ByteArray {
        validateBackupPassword(password)?.let { throw BackupException(it) }
        val plainBytes = encodeSnapshotJson(snapshot).toByteArray(Charsets.UTF_8)
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val key = deriveKey(password, salt, iterations)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(AAD_STRING.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plainBytes)

        val envelope = JSONObject().apply {
            put("format", BACKUP_FORMAT)
            put("version", BACKUP_VERSION)
            put("kdf", KDF_ALGO)
            put("iterations", iterations)
            put("salt", b64Encode(salt))
            put("iv", b64Encode(iv))
            put("cipher", "AES/GCM/NoPadding")
            put("ciphertext", b64Encode(ciphertext))
        }
        return envelope.toString(2).toByteArray(Charsets.UTF_8)
    }

    /**
     * 解密 `.ecardbak` 字节并解析为 [BackupSnapshot]。
     * 密码错误或文件被篡改时抛出带清晰中文原因的 [BackupException]。
     */
    fun decryptSnapshot(bytes: ByteArray, password: String): BackupSnapshot {
        if (bytes.isEmpty()) throw BackupException("备份文件为空")
        if (password.isEmpty()) throw BackupException("请输入备份密码")
        val text = bytes.toString(Charsets.UTF_8).trim()
        val env = runCatching { JSONObject(text) }.getOrNull()
            ?: throw BackupException("这不是有效的我的账本加密备份文件")
        if (env.optString("format") != BACKUP_FORMAT) {
            throw BackupException("文件格式不匹配，请选择由「我的账本」导出的备份文件")
        }
        val version = env.optInt("version", 0)
        if (version != BACKUP_VERSION) {
            throw BackupException("暂不支持此备份版本（v$version），请更新 App 后再试")
        }
        val iterations = env.optInt("iterations", KDF_ITERATIONS).coerceIn(10_000, 1_000_000)
        val salt = runCatching { b64Decode(env.getString("salt")) }.getOrNull()
            ?: throw BackupException("备份文件已损坏（缺少加密盐）")
        val iv = runCatching { b64Decode(env.getString("iv")) }.getOrNull()
            ?: throw BackupException("备份文件已损坏（缺少向量）")
        val ciphertext = runCatching { b64Decode(env.getString("ciphertext")) }.getOrNull()
            ?: throw BackupException("备份文件已损坏（缺少密文）")

        val key = deriveKey(password, salt, iterations)
        val plainBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD_STRING.toByteArray(Charsets.UTF_8))
            cipher.doFinal(ciphertext)
        } catch (_: AEADBadTagException) {
            throw BackupException("备份密码不正确，或备份文件已被修改损坏")
        } catch (e: Exception) {
            throw BackupException("解密失败：${e.message ?: "请检查备份密码与文件完整性"}")
        }

        return decodeSnapshotJson(plainBytes.toString(Charsets.UTF_8))
    }

    internal fun encodeSnapshotJson(snapshot: BackupSnapshot): String {
        val accountsArr = JSONArray()
        snapshot.accounts.forEach { a ->
            accountsArr.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("name", a.name)
                    put("type", a.type.name)
                    put("schoolId", a.schoolId ?: JSONObject.NULL)
                    put("balanceCents", a.balanceCents)
                    put("balanceManual", a.balanceManual)
                    put("enabled", a.enabled)
                    put("sortOrder", a.sortOrder)
                },
            )
        }

        val entriesArr = JSONArray()
        snapshot.entries.forEach { e ->
            entriesArr.put(
                JSONObject().apply {
                    put("orderId", e.orderId)
                    put("timeText", e.timeText)
                    put("epochMillis", e.epochMillis)
                    put("amountCents", e.amountCents)
                    put("isIncome", e.isIncome)
                    put("kind", e.kind)
                    put("merchant", e.merchant)
                    put("payName", e.payName)
                    put("balanceCents", e.balanceCents)
                    put("toAccount", e.toAccount)
                    put("category", e.category)
                    put("note", e.note)
                    put("manual", e.manual)
                    put("accountId", e.accountId)
                    put("source", e.source.name)
                    put("isTransfer", e.isTransfer)
                    put("transferGroupId", e.transferGroupId ?: JSONObject.NULL)
                    put("rawText", e.rawText)
                    put("tags", EntryTags.encode(e.tags))
                },
            )
        }

        val deletedArr = JSONArray()
        snapshot.deletedOrders.forEach { (oid, ts) ->
            deletedArr.put(
                JSONObject().apply {
                    put("orderId", oid)
                    put("deletedAt", ts)
                },
            )
        }

        val prefsObj = JSONObject()
        filterSafePreferences(snapshot.preferences).forEach { (k, v) -> prefsObj.put(k, v) }

        return JSONObject().apply {
            put("schemaVersion", BACKUP_VERSION)
            put("exportedAt", snapshot.exportedAt)
            put("accounts", accountsArr)
            put("entries", entriesArr)
            put("deletedOrders", deletedArr)
            put("preferences", prefsObj)
        }.toString()
    }

    internal fun decodeSnapshotJson(jsonText: String): BackupSnapshot {
        val root = runCatching { JSONObject(jsonText) }.getOrNull()
            ?: throw BackupException("备份内容解析失败，文件可能已损坏")

        val accounts = ArrayList<Account>()
        val accountsArr = root.optJSONArray("accounts") ?: JSONArray()
        for (i in 0 until accountsArr.length()) {
            val o = accountsArr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            if (id.isEmpty()) continue
            accounts += Account(
                id = id,
                name = o.optString("name").ifBlank { id },
                type = runCatching { AccountType.valueOf(o.optString("type")) }
                    .getOrDefault(AccountType.OTHER),
                schoolId = if (o.isNull("schoolId")) null else o.optString("schoolId").ifBlank { null },
                balanceCents = o.optLong("balanceCents", 0L),
                balanceManual = o.optBoolean("balanceManual", false),
                enabled = o.optBoolean("enabled", true),
                sortOrder = o.optInt("sortOrder", 0),
            )
        }

        val entries = ArrayList<LedgerEntry>()
        val entriesArr = root.optJSONArray("entries") ?: JSONArray()
        for (i in 0 until entriesArr.length()) {
            val o = entriesArr.optJSONObject(i) ?: continue
            val orderId = o.optString("orderId").trim()
            if (orderId.isEmpty()) continue
            entries += LedgerEntry(
                orderId = orderId,
                timeText = o.optString("timeText"),
                epochMillis = o.optLong("epochMillis", 0L),
                amountCents = o.optLong("amountCents", 0L),
                isIncome = o.optBoolean("isIncome", false),
                kind = o.optString("kind"),
                merchant = o.optString("merchant"),
                payName = o.optString("payName"),
                balanceCents = o.optLong("balanceCents", 0L),
                toAccount = o.optString("toAccount"),
                category = o.optString("category"),
                note = o.optString("note"),
                manual = o.optBoolean("manual", false),
                accountId = o.optString("accountId").ifEmpty { AccountIds.MIGRATION_DEFAULT_CAMPUS },
                source = runCatching { EntrySource.valueOf(o.optString("source")) }
                    .getOrDefault(EntrySource.SYNC),
                isTransfer = o.optBoolean("isTransfer", false),
                transferGroupId = if (o.isNull("transferGroupId")) {
                    null
                } else {
                    o.optString("transferGroupId").ifBlank { null }
                },
                rawText = o.optString("rawText"),
                tags = EntryTags.parse(o.optString("tags")),
            )
        }

        val deletedOrders = ArrayList<Pair<String, Long>>()
        val deletedArr = root.optJSONArray("deletedOrders") ?: JSONArray()
        for (i in 0 until deletedArr.length()) {
            val o = deletedArr.optJSONObject(i) ?: continue
            val oid = o.optString("orderId").trim()
            if (oid.isNotEmpty()) deletedOrders += oid to o.optLong("deletedAt", 0L)
        }

        val prefs = LinkedHashMap<String, String>()
        val prefsObj = root.optJSONObject("preferences")
        if (prefsObj != null) {
            val keys = prefsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                prefs[k] = prefsObj.optString(k)
            }
        }

        return BackupSnapshot(
            exportedAt = root.optLong("exportedAt", 0L),
            accounts = accounts,
            entries = entries,
            deletedOrders = deletedOrders,
            preferences = filterSafePreferences(prefs),
        )
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        val raw = try {
            SecretKeyFactory.getInstance(KDF_ALGO).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return SecretKeySpec(raw, "AES")
    }

    private fun b64Encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun b64Decode(text: String): ByteArray = Base64.getDecoder().decode(text.trim())
}
