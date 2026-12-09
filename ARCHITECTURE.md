# EcardLedger（我的账本）架构文档

> 最后更新：2026-11-28  
> 适用范围：`EcardLedger/` Android 客户端（包名 `com.morchid.ecardledger`）

---

## 1. 项目定位与核心设计原则

**我的账本（EcardLedger）** 是一款**纯本地、离线优先**的 Android 个人记账应用，主打校园与日常多渠道自动进账：

1. **零服务器、纯本机存储**：无自建后端、无统计埋点、无广告 SDK；除向用户自己绑定的学校服务器同步校园卡外不发任何网络请求。
2. **多源静默互补**：校园卡同步 + 微信/支付宝系统通知监听 + 可选无障碍支付页静默读取 + 官方 CSV/XLSX/加密 ZIP 账单导入，通过统一对账规则去重与详情回填。
3. **以「分」为整数单位**：全链路金额使用 `Long`（分）存储与运算，用户输入统一经 `BigDecimal` 严格转换，杜绝浮点精度与 `NaN/Infinity` 问题。
4. **隐私最小边界**：校园卡密码与网页登录会话经 Android Keystore AES-256-GCM 加密；本机锁密码经 PBKDF2-HMAC-SHA256 加盐哈希；无障碍与通知只读白名单支付应用，不申请模拟点击权限、不弹浮窗。

---

## 2. 技术栈与构建环境

| 维度 | 配置 |
| :--- | :--- |
| 语言与 UI | Kotlin `2.0.21`、Jetpack Compose（BOM `2024.10.01`）+ Material 3 |
| Android 构建 | AGP `8.7.3`、Gradle `8.9`、`compileSdk = 35`、`targetSdk = 35`、`minSdk = 26` |
| 本地存储 | 原生 Android SQLite（`SQLiteOpenHelper` v4，启用 WAL 模式） |
| 安全与加密 | `AndroidKeyStore`（AES-256-GCM）、PBKDF2-HMAC-SHA256（100,000 轮） |
| 账单解压 | `net.lingala.zip4j:zip4j:2.11.5`（支持微信加密 ZIP）+ 自研轻量化 `XlsxReader` |
| 测试栈 | JUnit 4、`Robolectric 4.17`（JVM SQLite + Compose 无头 UI 渲染测试）、`org.json` |
| 发布压缩 | Release 构建开启 R8（`isMinifyEnabled = true`、`isShrinkResources = true`）与本地 JKS 签名 |

> 离线构建命令（本机 JDK 17 + Gradle 8.9）：
> `gradle.bat testDebugUnitTest assembleDebug assembleRelease --offline`

---

## 3. 系统分层与模块结构

```mermaid
flowchart TB
    subgraph UI["UI 层 (ui/ + MainActivity)"]
        Main["MainActivity\n三标签页 + 返回栈 + ON_RESUME刷新"]
        VM["LedgerViewModel\nStateFlow<UiState>"]
        Screens["Asset / Ledger / Profile\nBindingCenter / NotificationSetup\nImport / Login / LocalAuth / Permissions"]
    end

    subgraph Capture["自动采集层"]
        Notif["notification/\nPaymentNotificationService\nPaymentNotificationParser"]
        A11y["accessibility/\nPaymentAccessibilityService\nPaymentScreenParser\nCheckoutDraftCache / RedPacketSendTracker"]
        Bill["data/BillFileReader\nBillImporter / XlsxReader"]
        Campus["data/school/ + EcardApi\nHttpClient / AesPwd"]
    end

    subgraph Domain["仓库与存储层 (data/)"]
        Repo["LedgerRepository\n三方融合 / 内部转账配对 / 余额计算 / 限流"]
        Db["LedgerDb (进程级共享单例, WAL)\nSQLite v4"]
        Cred["CredentialStore (Keystore AES-GCM)\nLocalAuth (PBKDF2)"]
    end

    Main --> VM
    Screens --> VM
    VM --> Repo
    Notif -->|"读取草稿 + 入库/去重"| Repo
    A11y -->|"写入草稿 / 确认入库/补全"| Repo
    A11y <-->|"60s 内存草稿共享"| Notif
    Bill --> Repo
    Campus --> Repo
    Repo --> Db
    Repo --> Cred
```

### 3.1 `data/` 数据与业务核心
- **`LedgerDb.kt`**：SQLite v4 封装。启用 `WAL` 并发读写，提供 `inTransaction {}` 原子批写入与 `LedgerDb.shared(context)` 进程级单例（按 `applicationContext` 引用隔离，确保主界面、通知服务与无障碍服务共享同一连接，同时不破坏 Robolectric 单测隔离）；内置 `sumSignedAfter`、`countAfter`、`entriesSince`、`autoEntriesBetween`、`entriesForAccountBetween`、`enrichEntry` 等 SQL 聚合与增量更新方法。
- **`LedgerRepository.kt`**：统一领域入口，负责：
  - 校园卡登录/网页会话管理、同步限流（`SyncThrottle` + `SyncThrottlePolicy`）与流水落库；
  - 微信/支付宝账户管理与余额模型；
  - 三方自动记账静默融合（通知 × 无障碍 × 官方账单导入回填）；
  - 内部转账自动配对与全量重扫（内存滑窗算法 + `TransferMatcher`）；
  - 自动分类规则（`AutoCategory` 二级分类树 `"一级/二级"`）；
  - 本机账号鉴权、外观偏好、每日省钱计划与本地诊断日志。
- **`Model.kt`**：核心模型 `Account`、`AccountType`（`CAMPUS_CARD` / `WECHAT` / `ALIPAY` / `OTHER`）、`EntrySource`（`SYNC` / `NOTIFICATION` / `ACCESSIBILITY` / `IMPORT` / `MANUAL`）、`LedgerEntry`、`LocalAccount`、`NotificationLogEntry`。
- **`CredentialStore.kt` & `LocalAuth.kt`**：
  - `CredentialStore` 用 Keystore AES-256-GCM 加密存储校园卡学号/密码及网页登录会话 `WebSession(token, cookieHeader, userAgent)`，启动时自动迁移并清除历史 SQLite 明文键；
  - `LocalAuth` 用 PBKDF2-HMAC-SHA256 派生本机锁屏口令哈希（校验时固定耗时防用户名枚举）。
- **`EcardApi.kt` & `HttpClient.kt` & `AesPwd.kt` & `WebSessionBridge.kt`**：
  - 金智 CAS + 新中新一卡通协议实现；`HttpClient` 在跨 Host 3xx 重定向时剥离 `Authorization` / `synjones-auth` / `Cookie`；`parseTurnoverBody` 严格校验 HTTP 状态码与业务 `code`/`success`。
- **`school/`**：`SchoolProfile` / `SchoolRegistry`（已实测中南大学 `CSU`，预留多校与自定义配置模型）、`CampusCardProvider`、`SchoolTime`（按学校时区统一墙上时间解析）。
- **`BillFileReader.kt` & `BillImporter.kt` & `XlsxReader.kt`**：支持微信/支付宝 CSV（UTF-8 BOM / GBK 回退）、XLSX 与加密 ZIP（ZIP 内优先选 `.csv` 避免 `README.txt` 误触发密码提示），按列名动态映射表头。
- **`TransferMatcher.kt`**：纯函数内部转账匹配器（方向相反、金额精确相等、异账户、±2 小时、渠道关键词一致）。
- **`ImageStore.kt`**：头像与顶部轮换图私有目录导入与按屏宽下采样解码。

### 3.2 `notification/` 通知自动记账子系统
- **`PaymentNotificationService.kt`**：继承 `NotificationListenerService`，单线程后台队列 `payment-notif-worker` 异步落库；支持消费 `CheckoutDraftCache` 合并收银台抓取的真实商户与付款方式；对微信单条升级为 `[N条]` 合并摘要的场景使用语义指纹 `paymentFingerprint(..., occurrenceIndex)` 去重且不吞同分钟真实多笔交易。
- **`PaymentNotificationParser.kt`**：三态解析（`Ignore` / `NeedsReview` / `Parsed` / `ParsedMany`）。采用**发送方白名单优先 + 平台特有措辞兜底**拦截普通聊天消息，自动剔除「已优惠/立减」金额。
- **`ListenerState.kt`**：同进程通知服务绑定状态标记，用于检测 MIUI/HyperOS 权限已授但服务被拒绑的异常。

### 3.3 `accessibility/` 无障碍支付页静默读取子系统（可选增强）
- **`PaymentAccessibilityService.kt`**：仅监听 `com.tencent.mm` 与 `com.eg.android.AlipayGphone`，声明 `canPerformGestures="false"`、`flagDefault|flagIncludeNotImportantViews|flagReportViewIds|flagRetrieveInteractiveWindows`；后台单线程 `payment-a11y-worker` 处理；跳过所有 `isPassword` 节点；切入支付/红包页面时自动预约 +350ms/+950ms 延迟重读并采集 `TYPE_VIEW_TEXT_CHANGED` 事件文本。
- **`PaymentScreenParser.kt`**：无 `resource-id` 依赖的纯文本语义解析器，支持：
  - 阶段 A `Draft`：微信/支付宝收银台（提取商户 + 付款方式，剔除 `零钱(剩余¥…)` 等余额数字，绝不直接入账）；
  - 阶段 B `Confirmed`：支付成功页、微信红包详情页（准确取「已存入零钱」前的个人金额）、转账详情页（忽略待收款/已关闭）、账单详情页（提取商品、付款方式、支付时间、交易单号）；
  - 聊天界面硬守门（含诊断隐私保护，绝不记录聊天原文）。
- **`AccessibilityState.kt`**：
  - `AccessibilityState`：同进程连接状态；
  - `CheckoutDraftCache`：60 秒收银台草稿缓存（立减场景 30 秒回退匹配，消费一次即清）；
  - `RedPacketSendTracker`：微信发红包状态机（`PREPARING → PAYING → RETURNING_TO_PREPARE(1.8s宽限) → 完成/取消`）。

### 3.4 `ui/` 界面与交互层
- **`MainActivity.kt`**：单 Activity + 极简 `mutableStateListOf<Screen>` 返回栈；底部三标签 `HorizontalPager`（流水 / 资产 / 我的，默认落资产页）；`ON_RESUME` 自动刷新列表与余额；外部账单分享/打开必须等本机密码锁解锁后才消费；支持 token 过期自动弹出 `CampusWebLoginDialog` 恢复并重试同步。
- **`LedgerViewModel.kt`**：单一 `StateFlow<UiState>` 驱动全应用；`refresh()` 统一汇总账户、SQL 余额、今日收支、通知/无障碍状态与外观设置。
- **`AkDesign.kt` & `Theme.kt`**：明日方舟风格设计系统，4 种底色（`AkBase`）× 6 种主题色（`AkAccent`），以 Compose `mutableStateOf` 实现就地无闪烁换肤（不重置导航栈与动画）。
- **页面分工**：
  - `AssetScreen.kt`：顶部轮换图、总资产悬浮置顶栏、今日收支与明细、省钱计划、今日分类占比、账户明细；
  - `LedgerScreen.kt`：按全部/日/月/年分组、日期条、账户与待确认筛选、批量删除、周期收支与转账排除说明；
  - `ProfileScreen.kt`：头像、外观换肤、顶部图片管理、省钱计划设置、改密、锁定、绑定与无障碍状态总览；
  - `BindingCenterScreen.kt`：高校选择/校园卡绑定解绑、微信/支付宝渠道开关与余额快照录入；
  - `NotificationSetupScreen.kt`：通知使用权 + 无障碍 4 步引导（含 Android 13+ 受限设置与小米防杀）+ 双向自检 + 本地诊断 + 内部转账重扫；
  - `ImportScreen.kt`：微信/支付宝官方账单半自动引导、文件选择、加密 ZIP 就地输密；
  - `LoginScreen.kt` & `CampusWebLogin.kt`：账号密码/验证码登录与内嵌 WebView 网页登录（含 `ecardHost` 域名校验与退出销毁）；
  - `HomeScreen.kt` / `StatsScreen.kt` / `Charts.kt`：`HomeScreen` 已被三标签页替代，目前仍承载 `AssetsCard` / `AccountChips` / `EntryRow` / `CategoryPickerDialog` 等共享组件；`StatsScreen` & `Charts` 尚未接入新导航。

---

## 4. 关键机制与数据不变式

### 4.1 三方自动记账静默融合
1. **收银台草稿 → 支付成功页 / 通知**：收银台（阶段 A）仅暂存 60 秒内存草稿；支付成功页或通知（阶段 B）确认扣款后消费草稿，补全真实商户名，并将付款方式按 `付款方式：xxx` 写入 `note`（同时写 `payName`）。
2. **通知 ↔ 无障碍双向去重（±3 分钟）**：同账户、同方向、同金额的记录不会重复插入；后到一方若信息更具体，通过 `enrichExistingEntry` 原地升级泛称商户、分类（仅当原分类为「其他」时）与备注，绝不覆盖用户手动修改。
3. **待确认自动补全（±10 分钟）**：微信红包/转账通知因不含金额先记为 0 元 `KIND_NEEDS_REVIEW`；后续无障碍读到红包/转账详情页，或用户导入官方账单时，直接原地 `confirmEntry` 补全金额、方向、对方与付款方式，余额随之自动更新。
4. **官方账单回填升级（±2 小时）**：导入官方 CSV/XLSX 匹配到已有的 `NOTIFICATION` 或 `ACCESSIBILITY` 记录时，不插第二条，而是将官方真实商户、商品说明、付款方式回填到原记录上。

### 4.2 账户余额计算模型
- **校园卡（`balanceManual = false`）**：直接使用校园卡接口同步回来的权威余额。
- **微信 / 支付宝 / 手动账户（`balanceManual = true`）**：`当前余额 = 用户填写的快照余额 + SQL SUM(快照时刻之后该账户所有流水 signedCents)`，不受列表 2000 条展示上限截断；删掉记录或补全待确认后余额自动联动。

### 4.3 墓碑表防复活（`deleted_orders`）
用户删除任意流水时，同步把 `order_id` 写入 `deleted_orders` 表；后续校园卡同步、重复通知或重复导入账单遇到该 `order_id` 时一律跳过，防止已删记录复活。

---

## 5. 数据库 Schema（SQLite v4）

| 表名 | 用途 | 关键字段 / 约束 |
| :--- | :--- | :--- |
| `entries` | 全部账目流水 | `order_id UNIQUE`, `epoch_millis`, `amount_cents`, `is_income`, `kind`, `merchant`, `pay_name`, `category`, `note`, `account_id`, `source`, `is_transfer`, `transfer_group_id`, `raw_text`；索引 `idx_entries_epoch`、`idx_entries_account` |
| `accounts` | 多资金账户 | `id PK`, `name`, `type`, `school_id`, `balance_cents`, `balance_manual`, `enabled`, `sort_order` |
| `local_account` | 本机锁屏账号 | 单行约束 `id = 1`, `username`, `password_hash`, `salt`, `iterations` |
| `deleted_orders` | 删除墓碑与已对账单号 | `order_id PK`, `deleted_at` |
| `meta` | 键值配置 | 学校 ID、同步时间、限流状态、余额快照时刻、预算、外观、白名单、诊断日志等（不再存明文网页会话） |

---

## 6. 测试体系现状

当前自动化单元测试基线（`gradle testDebugUnitTest --offline`）：**364 通过 / 0 失败 / 2 跳过**（`EcardLiveIT` 需学校实测环境变量）。

- **数据与协议**：`LedgerDbTest`、`LedgerRepositoryTest`、`TransferMatcherTest`、`BillImporterTest`、`BillFileReaderTest`、`XlsxReaderTest`、`AutoCategoryTest`、`AesPwdTest`、`CasLoginFormTest`、`CasSessionReuseTest`、`CredentialStoreTest`、`LocalAuthTest`、`LocalAccountTest`、`SyncThrottleTest`、`SyncThrottlePolicyTest`、`SyncPolicyTest`、`SchoolRegistryTest`、`SchoolTimeTest`。
- **自动采集**：`PaymentNotificationParserTest`、`PaymentAccessibilityTest`。
- **界面渲染**：`UiRenderTest`（Robolectric Compose 无头渲染）、`LedgerGroupingTest`、`LegalDocsTest`。
