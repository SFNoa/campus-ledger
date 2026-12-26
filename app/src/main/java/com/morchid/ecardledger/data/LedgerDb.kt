package com.morchid.ecardledger.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * SQLite 存储。
 *
 * v1 → v2 的变化（对应「多账户 + 内部转账」扩展）：
 *  - 新增 `accounts` 表：校园卡/微信/支付宝各自独立记账，余额分开维护
 *  - `entries` 增加 account_id / source / is_transfer / transfer_group_id / raw_text
 *  - 老数据（没有 account_id 的）在迁移时统一归到校园卡账户，并把原来的余额 meta 搬过来
 */
class LedgerDb(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    init {
        // 开启 WAL：允许并发读写，降低前台同步与后台通知监听同时写库触发 database locked 的概率
        runCatching { setWriteAheadLoggingEnabled(true) }
    }

    /** 把批量写入包进单个 SQLite 事务，避免逐条刷盘并保证原子性 */
    fun <T> inTransaction(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val result = block()
            db.setTransactionSuccessful()
            result
        } finally {
            db.endTransaction()
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE entries (
                id                INTEGER PRIMARY KEY AUTOINCREMENT,
                order_id          TEXT    NOT NULL UNIQUE,
                time_text         TEXT    NOT NULL,
                epoch_millis      INTEGER NOT NULL,
                amount_cents      INTEGER NOT NULL,
                is_income         INTEGER NOT NULL,
                kind              TEXT    NOT NULL DEFAULT '',
                merchant          TEXT    NOT NULL DEFAULT '',
                pay_name          TEXT    NOT NULL DEFAULT '',
                balance_cents     INTEGER NOT NULL DEFAULT 0,
                to_account        TEXT    NOT NULL DEFAULT '',
                category          TEXT    NOT NULL DEFAULT '',
                note              TEXT    NOT NULL DEFAULT '',
                manual            INTEGER NOT NULL DEFAULT 0,
                account_id        TEXT    NOT NULL DEFAULT '',
                source            TEXT    NOT NULL DEFAULT 'SYNC',
                is_transfer       INTEGER NOT NULL DEFAULT 0,
                transfer_group_id TEXT,
                raw_text          TEXT    NOT NULL DEFAULT '',
                tags              TEXT    NOT NULL DEFAULT ''
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_entries_epoch ON entries(epoch_millis DESC)")
        db.execSQL("CREATE INDEX idx_entries_account ON entries(account_id, epoch_millis DESC)")
        createAccountsTable(db)
        createLocalAccountTable(db)
        createDeletedOrdersTable(db)
        db.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
    }

    /**
     * 用户删除过的记录 id（墓碑表）。
     * 只存 id，不存内容 —— 删了就是删了。
     */
    private fun createDeletedOrdersTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS deleted_orders (
                order_id   TEXT PRIMARY KEY,
                deleted_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE entries ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 4) {
            createDeletedOrdersTable(db)
        }
        if (oldVersion < 3) {
            createLocalAccountTable(db)
        }
        if (oldVersion < 2) {
            createAccountsTable(db)
            db.execSQL("ALTER TABLE entries ADD COLUMN account_id TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE entries ADD COLUMN source TEXT NOT NULL DEFAULT 'SYNC'")
            db.execSQL("ALTER TABLE entries ADD COLUMN is_transfer INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE entries ADD COLUMN transfer_group_id TEXT")
            db.execSQL("ALTER TABLE entries ADD COLUMN raw_text TEXT NOT NULL DEFAULT ''")
            // 老数据全部属于校园卡账户
            db.execSQL(
                "UPDATE entries SET account_id = ? WHERE account_id = ''",
                arrayOf(AccountIds.MIGRATION_DEFAULT_CAMPUS),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_entries_account ON entries(account_id, epoch_millis DESC)",
            )
            // 把原来存在 meta 里的校园卡余额搬进账户表（余额不再散落在 meta 里）
            val legacyBalance = runCatching {
                db.rawQuery("SELECT v FROM meta WHERE k = 'card_balance_cents'", null).use {
                    if (it.moveToFirst()) it.getString(0)?.toLongOrNull() else null
                }
            }.getOrNull()
            db.execSQL(
                """
                INSERT OR IGNORE INTO accounts
                    (id, name, type, school_id, balance_cents, balance_manual, enabled, sort_order)
                VALUES (?, ?, ?, ?, ?, 0, 1, 0)
                """.trimIndent(),
                arrayOf(
                    AccountIds.MIGRATION_DEFAULT_CAMPUS,
                    "校园卡",
                    AccountType.CAMPUS_CARD.name,
                    "csu",
                    (legacyBalance ?: 0L).toString(),
                ),
            )
        }
    }

    /**
     * 本机账号表。**单行表**（`CHECK (id = 1)`），因为一个 App 只需要一个本机账号。
     * 用表而不是 meta，是为了让「本机账号」成为一等概念，并且带上创建/修改时间。
     */
    private fun createLocalAccountTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS local_account (
                id            INTEGER PRIMARY KEY CHECK (id = 1),
                username      TEXT    NOT NULL,
                password_hash TEXT    NOT NULL,
                salt          TEXT    NOT NULL,
                iterations    INTEGER NOT NULL,
                created_at    INTEGER NOT NULL,
                updated_at    INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    private fun createAccountsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS accounts (
                id             TEXT    PRIMARY KEY,
                name           TEXT    NOT NULL,
                type           TEXT    NOT NULL,
                school_id      TEXT,
                balance_cents  INTEGER NOT NULL DEFAULT 0,
                balance_manual INTEGER NOT NULL DEFAULT 1,
                enabled        INTEGER NOT NULL DEFAULT 1,
                sort_order     INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------ 账户

    fun accounts(): List<Account> {
        val out = ArrayList<Account>()
        readableDatabase.query(
            "accounts", null, null, null, null, null, "sort_order ASC, id ASC",
        ).use { c ->
            while (c.moveToNext()) out += c.toAccount()
        }
        return out
    }

    fun account(id: String): Account? =
        readableDatabase.query("accounts", null, "id = ?", arrayOf(id), null, null, null).use {
            if (it.moveToFirst()) it.toAccount() else null
        }

    /** 不存在才插入；已存在则保留原记录（不覆盖用户改过的余额） */
    fun ensureAccount(account: Account): Boolean {
        val values = ContentValues().apply {
            put("id", account.id)
            put("name", account.name)
            put("type", account.type.name)
            put("school_id", account.schoolId)
            put("balance_cents", account.balanceCents)
            put("balance_manual", if (account.balanceManual) 1 else 0)
            put("enabled", if (account.enabled) 1 else 0)
            put("sort_order", account.sortOrder)
        }
        val rowId = writableDatabase.insertWithOnConflict(
            "accounts", null, values, SQLiteDatabase.CONFLICT_IGNORE,
        )
        return rowId != -1L
    }

    fun updateAccountBalance(id: String, balanceCents: Long) {
        writableDatabase.update(
            "accounts", ContentValues().apply { put("balance_cents", balanceCents) },
            "id = ?", arrayOf(id),
        )
    }

    fun updateAccount(account: Account) {
        writableDatabase.update(
            "accounts",
            ContentValues().apply {
                put("name", account.name)
                put("balance_cents", account.balanceCents)
                put("balance_manual", if (account.balanceManual) 1 else 0)
                put("enabled", if (account.enabled) 1 else 0)
                put("sort_order", account.sortOrder)
            },
            "id = ?", arrayOf(account.id),
        )
    }

    fun deleteAccount(id: String) {
        writableDatabase.delete("accounts", "id = ?", arrayOf(id))
    }

    /** 恢复备份时完整写入账户（存在则覆盖） */
    fun upsertAccount(account: Account) {
        val values = ContentValues().apply {
            put("id", account.id)
            put("name", account.name)
            put("type", account.type.name)
            put("school_id", account.schoolId)
            put("balance_cents", account.balanceCents)
            put("balance_manual", if (account.balanceManual) 1 else 0)
            put("enabled", if (account.enabled) 1 else 0)
            put("sort_order", account.sortOrder)
        }
        writableDatabase.insertWithOnConflict(
            "accounts", null, values, SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    private fun android.database.Cursor.toAccount(): Account {
        fun col(n: String) = getColumnIndexOrThrow(n)
        return Account(
            id = getString(col("id")),
            name = getString(col("name")),
            type = runCatching { AccountType.valueOf(getString(col("type"))) }
                .getOrDefault(AccountType.OTHER),
            schoolId = getString(col("school_id")),
            balanceCents = getLong(col("balance_cents")),
            balanceManual = getInt(col("balance_manual")) == 1,
            enabled = getInt(col("enabled")) == 1,
            sortOrder = getInt(col("sort_order")),
        )
    }

    // ------------------------------------------------------------ 写入

    /** @return true 表示新插入，false 表示 orderId 已存在或被用户删除过 */
    fun insert(entry: LedgerEntry): Boolean {
        // 用户删掉的记录不要自己回来：
        // 同步会重放校园卡流水、重复通知会重放同样的指纹，所以必须查墓碑。
        if (isDeleted(entry.orderId)) return false
        val values = ContentValues().apply {
            put("order_id", entry.orderId)
            put("time_text", entry.timeText)
            put("epoch_millis", entry.epochMillis)
            put("amount_cents", entry.amountCents)
            put("is_income", if (entry.isIncome) 1 else 0)
            put("kind", entry.kind)
            put("merchant", entry.merchant)
            put("pay_name", entry.payName)
            put("balance_cents", entry.balanceCents)
            put("to_account", entry.toAccount)
            put("category", entry.category)
            put("note", entry.note)
            put("manual", if (entry.manual) 1 else 0)
            put("account_id", entry.accountId)
            put("source", entry.source.name)
            put("is_transfer", if (entry.isTransfer) 1 else 0)
            put("transfer_group_id", entry.transferGroupId)
            put("raw_text", entry.rawText)
            put("tags", EntryTags.encode(entry.tags))
        }
        val rowId = writableDatabase.insertWithOnConflict(
            "entries", null, values, SQLiteDatabase.CONFLICT_IGNORE,
        )
        return rowId != -1L
    }

    /** 撤回删除：在单事务内移除墓碑并重新写回被删账目 */
    fun restoreDeletedEntry(entry: LedgerEntry): Boolean = inTransaction {
        writableDatabase.delete("deleted_orders", "order_id = ?", arrayOf(entry.orderId))
        insert(entry)
    }

    fun updateCategory(orderId: String, category: String) {
        writableDatabase.update(
            "entries", ContentValues().apply { put("category", category) },
            "order_id = ?", arrayOf(orderId),
        )
    }

    fun updateNote(orderId: String, note: String) {
        writableDatabase.update(
            "entries", ContentValues().apply { put("note", note) },
            "order_id = ?", arrayOf(orderId),
        )
    }

    fun updateTags(orderId: String, tagsEncoded: String) {
        writableDatabase.update(
            "entries", ContentValues().apply { put("tags", tagsEncoded) },
            "order_id = ?", arrayOf(orderId),
        )
    }

    /**
     * 改一笔记录的**名称**（交易对方/商户）。
     *
     * 账单和通知里的名字经常没法看：微信写「商户消费」「微信支付转账」，
     * 校园卡写「POS消费」—— 改成「三食堂」「充饭卡」是很自然的需求。
     */
    fun updateMerchant(orderId: String, merchant: String) {
        writableDatabase.update(
            "entries", ContentValues().apply { put("merchant", merchant) },
            "order_id = ?", arrayOf(orderId),
        )
    }

    /** 全字段编辑单条账目（金额、方向、商户、分类、备注、归属账户、时间与可选标签） */
    fun updateEntryFields(
        orderId: String,
        amountCents: Long,
        isIncome: Boolean,
        kind: String,
        merchant: String,
        category: String,
        note: String,
        accountId: String,
        timeText: String,
        epochMillis: Long,
        tagsEncoded: String? = null,
    ) {
        writableDatabase.update(
            "entries",
            ContentValues().apply {
                put("amount_cents", amountCents)
                put("is_income", if (isIncome) 1 else 0)
                put("kind", kind)
                put("merchant", merchant)
                put("category", category)
                put("note", note)
                put("account_id", accountId)
                put("time_text", timeText)
                put("epoch_millis", epochMillis)
                if (tagsEncoded != null) put("tags", tagsEncoded)
            },
            "order_id = ?", arrayOf(orderId),
        )
    }

    /** 批量更新历史同名商户的分类（自学习规则应用到历史流水） */
    fun bulkUpdateCategoryByMerchant(merchant: String, category: String): Int =
        writableDatabase.update(
            "entries",
            ContentValues().apply { put("category", category) },
            "merchant = ?",
            arrayOf(merchant),
        )

    /** 批量重命名历史同名商户 */
    fun bulkRenameMerchant(oldMerchant: String, newMerchant: String): Int =
        writableDatabase.update(
            "entries",
            ContentValues().apply { put("merchant", newMerchant) },
            "merchant = ?",
            arrayOf(oldMerchant),
        )

    /**
     * 补全一条「待确认」记录：写金额与收支方向，并把待确认标记去掉。
     *
     * 补完之后它就变成一条正常账目 —— 账户余额是「快照 + 流水」算出来的，
     * 所以金额一进来余额立刻跟着变，不需要另外改余额。
     */
    fun confirmEntry(
        orderId: String,
        amountCents: Long,
        isIncome: Boolean,
        kind: String,
        category: String,
        /** 账单对账/无障碍补全时顺手补上商户名；null 表示保留原值 */
        merchant: String? = null,
        /** 补全后的备注（例如付款方式）；默认清空原待确认提示 */
        note: String = "",
        /** 支付方式名称；null 表示保留原值 */
        payName: String? = null,
        /** 按付款方式匹配到自定义银行卡等账户时同步迁移归属账户；null 表示保留原账户 */
        accountId: String? = null,
    ) {
        writableDatabase.update(
            "entries",
            ContentValues().apply {
                put("amount_cents", amountCents)
                put("is_income", if (isIncome) 1 else 0)
                put("kind", kind)
                put("category", category)
                put("note", note)
                if (!merchant.isNullOrBlank()) put("merchant", merchant)
                if (!payName.isNullOrBlank()) put("pay_name", payName)
                if (!accountId.isNullOrBlank()) put("account_id", accountId)
            },
            "order_id = ?", arrayOf(orderId),
        )
    }

    /**
     * 原地补全已有记录的详细字段（商户名、支付方式、分类、备注、原文、来源、归属账户）。
     * 只写入非 null 的字段，不动金额、时间与用户未要求修改的列。
     */
    fun enrichEntry(
        orderId: String,
        merchant: String? = null,
        payName: String? = null,
        category: String? = null,
        note: String? = null,
        rawText: String? = null,
        source: EntrySource? = null,
        accountId: String? = null,
    ) {
        val values = ContentValues()
        if (merchant != null) values.put("merchant", merchant)
        if (payName != null) values.put("pay_name", payName)
        if (category != null) values.put("category", category)
        if (note != null) values.put("note", note)
        if (rawText != null) values.put("raw_text", rawText)
        if (source != null) values.put("source", source.name)
        if (accountId != null) values.put("account_id", accountId)
        if (values.size() == 0) return
        writableDatabase.update("entries", values, "order_id = ?", arrayOf(orderId))
    }

    fun updateEntryAccount(orderId: String, accountId: String) {
        writableDatabase.update(
            "entries",
            ContentValues().apply { put("account_id", accountId) },
            "order_id = ?",
            arrayOf(orderId),
        )
    }

    /**
     * 把已有的 0 元「待确认」记录升级为更明确的收入待确认（预置 `is_income = 1`、名称与提示），
     * 方便用户点开直接补金额，且不插第二条重复占位。
     */
    fun upgradePendingIncome(
        orderId: String,
        merchant: String? = null,
        note: String? = null,
    ) {
        val values = ContentValues().apply {
            put("is_income", 1)
            if (!merchant.isNullOrBlank()) put("merchant", merchant)
            if (!note.isNullOrBlank()) put("note", note)
        }
        writableDatabase.update("entries", values, "order_id = ?", arrayOf(orderId))
    }

    /**
     * 记下「这个 orderId 已经处理过了」，重复导入时不要再插一条。
     *
     * 复用 `deleted_orders` 表（它本来就是「这个 id 别再插进来」的墓碑表）。
     * 账单对账时，某条账单已经把一笔「待确认」补全了，就该把账单自己的交易单号
     * 也记在这里 —— 否则下次导入同一份账单又会插一条重复的。
     */
    fun markOrderHandled(orderId: String) {
        val values = ContentValues().apply {
            put("order_id", orderId)
            put("deleted_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            "deleted_orders", null, values, SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    /** 把两条记录标记为同一笔内部转账 */
    fun markTransfer(orderIds: List<String>, groupId: String) {
        if (orderIds.isEmpty()) return
        val placeholders = orderIds.joinToString(",") { "?" }
        writableDatabase.execSQL(
            "UPDATE entries SET is_transfer = 1, transfer_group_id = ? WHERE order_id IN ($placeholders)",
            (listOf(groupId) + orderIds).toTypedArray(),
        )
    }

    /** 取消转账标记（用户手工解除配对时用） */
    fun clearTransferMarks(groupId: String) {
        writableDatabase.execSQL(
            "UPDATE entries SET is_transfer = 0, transfer_group_id = NULL WHERE transfer_group_id = ?",
            arrayOf(groupId),
        )
    }

    /** 按 orderId 单独取消转账标记（兜底修复 transfer_group_id 为 null 的历史单边内部转账） */
    fun clearTransferByOrderId(orderId: String) {
        writableDatabase.execSQL(
            "UPDATE entries SET is_transfer = 0, transfer_group_id = NULL WHERE order_id = ?",
            arrayOf(orderId),
        )
    }

    fun byOrderId(orderId: String): LedgerEntry? =
        readableDatabase.query("entries", null, "order_id = ?", arrayOf(orderId), null, null, null)
            .use { if (it.moveToFirst()) it.toEntry() else null }

    fun transferGroup(groupId: String): List<LedgerEntry> =
        query("transfer_group_id = ?", arrayOf(groupId), 50)

    /**
     * 删除一条记录，并**留下墓碑**。
     *
     * 墓碑是必需的：校园卡流水会在下次同步时按 orderId 重放，通知也会因为重复投递而重放，
     * 不留墓碑的话删掉的东西会自己长回来 —— 用户会以为「删了没用」。
     */
    fun delete(orderId: String) {
        writableDatabase.delete("entries", "order_id = ?", arrayOf(orderId))
        writableDatabase.insertWithOnConflict(
            "deleted_orders", null,
            ContentValues().apply {
                put("order_id", orderId)
                put("deleted_at", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    /** 这个 orderId 是否被用户删除过 */
    fun isDeleted(orderId: String): Boolean =
        readableDatabase.rawQuery(
            "SELECT 1 FROM deleted_orders WHERE order_id = ?",
            arrayOf(orderId),
        ).use { it.moveToFirst() }

    // ------------------------------------------------------------ 查询

    fun all(limit: Int = 2000): List<LedgerEntry> = query(null, null, limit)

    fun byAccount(accountId: String, limit: Int = 2000): List<LedgerEntry> =
        query("account_id = ?", arrayOf(accountId), limit)

    fun between(fromMillis: Long, toMillis: Long, limit: Int = 5000): List<LedgerEntry> =
        query("epoch_millis >= ? AND epoch_millis < ?", arrayOf("$fromMillis", "$toMillis"), limit)

    fun entriesSince(fromMillis: Long, limit: Int = 5000): List<LedgerEntry> =
        query("epoch_millis >= ?", arrayOf("$fromMillis"), limit)

    /** 账单导入去重用：只拉对应时间窗内的通知记录，不受 all() 2000 条上限截断 */
    fun notificationEntriesBetween(fromMillis: Long, toMillis: Long, limit: Int = 10000): List<LedgerEntry> =
        query(
            "source = ? AND epoch_millis >= ? AND epoch_millis <= ?",
            arrayOf(EntrySource.NOTIFICATION.name, "$fromMillis", "$toMillis"),
            limit,
        )

    /** 账单导入对账与补全用：拉对应时间窗内的自动记账记录（通知 + 无障碍支付页） */
    fun autoEntriesBetween(fromMillis: Long, toMillis: Long, limit: Int = 10000): List<LedgerEntry> =
        query(
            "source IN (?, ?) AND epoch_millis >= ? AND epoch_millis <= ?",
            arrayOf(EntrySource.NOTIFICATION.name, EntrySource.ACCESSIBILITY.name, "$fromMillis", "$toMillis"),
            limit,
        )

    /** 查询指定账户在短时间窗内的记录（通知与无障碍实时双向融合去重用） */
    fun entriesForAccountBetween(
        accountId: String,
        fromMillis: Long,
        toMillis: Long,
        limit: Int = 500,
    ): List<LedgerEntry> =
        query(
            "account_id = ? AND epoch_millis >= ? AND epoch_millis <= ?",
            arrayOf(accountId, "$fromMillis", "$toMillis"),
            limit,
        )

    /** SQL 直接聚合某账户在快照之后的净变动（分），不受 2000 条查询上限影响 */
    fun sumSignedAfter(accountId: String, sinceMillis: Long): Long =
        readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(CASE WHEN is_income = 1 THEN amount_cents ELSE -amount_cents END), 0) " +
                "FROM entries WHERE account_id = ? AND epoch_millis > ?",
            arrayOf(accountId, "$sinceMillis"),
        ).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    /** 快照之后该账户发生了几笔交易 */
    fun countAfter(accountId: String, sinceMillis: Long): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM entries WHERE account_id = ? AND epoch_millis > ?",
            arrayOf(accountId, "$sinceMillis"),
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    /** 最近一笔带余额字段的流水余额（分），避免为找余额去扫全表 */
    fun latestEntryBalanceCents(): Long? =
        readableDatabase.rawQuery(
            "SELECT balance_cents FROM entries WHERE balance_cents > 0 ORDER BY epoch_millis DESC LIMIT 1",
            null,
        ).use { if (it.moveToFirst()) it.getLong(0) else null }

    fun count(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM entries", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    fun countByAccount(accountId: String): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM entries WHERE account_id = ?", arrayOf(accountId),
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    /** 导出/备份专用：读取全量流水，不受界面分页上限约束 */
    fun allUnlimited(): List<LedgerEntry> {
        val out = ArrayList<LedgerEntry>()
        readableDatabase.query(
            "entries", null, null, null, null, null, "epoch_millis DESC",
        ).use { c ->
            while (c.moveToNext()) out += c.toEntry()
        }
        return out
    }

    /** 读取全部已删除墓碑，供加密备份还原时保持同步不回弹 */
    fun allDeletedOrders(): List<Pair<String, Long>> {
        val out = ArrayList<Pair<String, Long>>()
        readableDatabase.rawQuery(
            "SELECT order_id, deleted_at FROM deleted_orders ORDER BY deleted_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) out += c.getString(0) to c.getLong(1)
        }
        return out
    }

    fun insertDeletedOrder(orderId: String, deletedAt: Long) {
        if (orderId.isBlank()) return
        writableDatabase.insertWithOnConflict(
            "deleted_orders",
            null,
            ContentValues().apply {
                put("order_id", orderId)
                put("deleted_at", deletedAt)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    /** 清空账目、账户与墓碑（仅用于「覆盖恢复」单个事务内执行；不触碰本机登录账号） */
    fun clearLedgerDataForRestore() {
        writableDatabase.delete("entries", null, null)
        writableDatabase.delete("accounts", null, null)
        writableDatabase.delete("deleted_orders", null, null)
    }

    fun allMeta(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        readableDatabase.rawQuery("SELECT k, v FROM meta", null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
        }
        return out
    }

    private fun query(selection: String?, args: Array<String>?, limit: Int): List<LedgerEntry> {
        val out = ArrayList<LedgerEntry>()
        readableDatabase.query(
            "entries", null, selection, args, null, null, "epoch_millis DESC", "$limit",
        ).use { c ->
            while (c.moveToNext()) out += c.toEntry()
        }
        return out
    }

    private fun android.database.Cursor.toEntry(): LedgerEntry {
        fun col(n: String) = getColumnIndexOrThrow(n)
        return LedgerEntry(
            id = getLong(col("id")),
            orderId = getString(col("order_id")),
            timeText = getString(col("time_text")),
            epochMillis = getLong(col("epoch_millis")),
            amountCents = getLong(col("amount_cents")),
            isIncome = getInt(col("is_income")) == 1,
            kind = getString(col("kind")),
            merchant = getString(col("merchant")),
            payName = getString(col("pay_name")),
            balanceCents = getLong(col("balance_cents")),
            toAccount = getString(col("to_account")),
            category = getString(col("category")),
            note = getString(col("note")),
            manual = getInt(col("manual")) == 1,
            accountId = getString(col("account_id")).ifEmpty { AccountIds.MIGRATION_DEFAULT_CAMPUS },
            source = runCatching { EntrySource.valueOf(getString(col("source"))) }
                .getOrDefault(EntrySource.SYNC),
            isTransfer = getInt(col("is_transfer")) == 1,
            transferGroupId = getString(col("transfer_group_id")),
            rawText = getString(col("raw_text")),
            tags = getColumnIndex("tags").let { idx ->
                if (idx >= 0) EntryTags.parse(getString(idx)) else emptyList()
            },
        )
    }

    fun usedCategories(): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT category, COUNT(*) c FROM entries WHERE category <> '' GROUP BY category ORDER BY c DESC",
            null,
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

    // ------------------------------------------------------------ meta

    fun putMeta(key: String, value: String) {
        writableDatabase.insertWithOnConflict(
            "meta", null,
            ContentValues().apply { put("k", key); put("v", value) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun getMeta(key: String): String? =
        readableDatabase.rawQuery("SELECT v FROM meta WHERE k = ?", arrayOf(key)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    // ------------------------------------------------------------ 本机账号

    fun localAccount(): LocalAccount? =
        readableDatabase.rawQuery(
            "SELECT username, password_hash, salt, iterations, created_at, updated_at " +
                "FROM local_account WHERE id = 1",
            null,
        ).use { c ->
            if (!c.moveToFirst()) {
                null
            } else {
                LocalAccount(
                    username = c.getString(0),
                    passwordHash = c.getString(1),
                    salt = c.getString(2),
                    iterations = c.getInt(3),
                    createdAt = c.getLong(4),
                    updatedAt = c.getLong(5),
                )
            }
        }

    /** 单行表：写就是覆盖那唯一一行 */
    fun saveLocalAccount(account: LocalAccount) {
        writableDatabase.execSQL(
            """
            INSERT OR REPLACE INTO local_account
                (id, username, password_hash, salt, iterations, created_at, updated_at)
            VALUES (1, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf(
                account.username,
                account.passwordHash,
                account.salt,
                account.iterations,
                account.createdAt,
                account.updatedAt,
            ),
        )
    }

    fun deleteLocalAccount() {
        writableDatabase.execSQL("DELETE FROM local_account")
    }

    companion object {
        private const val DB_NAME = "ecard_ledger.db"
        private const val DB_VERSION = 5

        @Volatile
        private var sharedApp: Context? = null

        @Volatile
        private var sharedInstance: LedgerDb? = null

        /**
         * 进程级共享数据库实例（按 applicationContext 绑定）。
         *
         * Android 进程内只有一个 Application，主界面与通知监听服务共用同一个 SQLiteOpenHelper，
         * 避免多实例并发写同一数据库文件触发 SQLiteDatabaseLockedException；
         * Robolectric 每个测试方法会新建 Application，按引用比对会自动隔离。
         */
        fun shared(context: Context): LedgerDb {
            val app = context.applicationContext ?: context
            sharedInstance?.let { existing ->
                if (sharedApp === app) return existing
            }
            return synchronized(this) {
                val existing = sharedInstance
                if (existing != null && sharedApp === app) {
                    existing
                } else {
                    LedgerDb(app).also {
                        sharedApp = app
                        sharedInstance = it
                    }
                }
            }
        }
    }
}
