# EcardLedger（我的账本）架构文档

> 最后更新：2026-12-25  
> 适用范围：`EcardLedger/` Android 客户端（包名 `com.morchid.ecardledger`）

---

## 1. 项目定位与核心设计原则

**我的账本（EcardLedger）** 是一款**纯本地、离线优先**的 Android 个人与校园多渠道自动记账应用：

1. **零服务器、纯本机存储**：无自建后端、无统计埋点、无广告 SDK；除向用户自己绑定的学校服务器同步校园卡外不发任何网络请求。
2. **多源静默互补**：校园卡同步 + 微信/支付宝系统通知监听 + 可选无障碍支付页静默读取 + 免密三层离线补全 + 官方 CSV/XLSX/加密 ZIP 账单导入，通过统一对账规则去重、回填与跨账户自动归账。
3. **以「分」为整数单位**：全链路金额使用 `Long`（分）存储与运算，用户输入与四则算式统一经 `BigDecimal`（`AmountExpression`）严格转换，杜绝浮点精度与 `NaN/Infinity` 问题。
4. **隐私与安全最小边界**：校园卡密码与网页登录会话经 Android Keystore AES-256-GCM 加密；本机锁密码经 PBKDF2-HMAC-SHA256 加盐哈希；无障碍仅锁定微信/支付宝、声明 `canPerformGestures="false"`、硬跳过 `isPassword` 节点、绝不弹悬浮窗；备份文件严格过滤敏感凭据与日志。

---

## 2. 技术栈与构建环境

| 维度 | 配置 |
| :--- | :--- |
| 语言与 UI | Kotlin `2.0.21`、Jetpack Compose（BOM `2024.10.01`）+ Material 3 |
| Android 构建 | AGP `8.7.3`、Gradle `8.9`、`compileSdk = 35`、`targetSdk = 35`、`minSdk = 26` |
| 本地存储 | 原生 Android SQLite（`SQLiteOpenHelper` **v5**，启用 WAL 模式，进程级共享单例） |
| 安全与加密 | `AndroidKeyStore`（AES-256-GCM）、PBKDF2-HMAC-SHA256（本地锁 100k 轮 / 离线备份 120k 轮） |
| 账单与图片 | `net.lingala.zip4j:zip4j:2.11.5`（微信加密 ZIP）、自研 `XlsxReader`、系统原生 `ExifInterface` |
| 测试栈 | JUnit 4、`Robolectric 4.17`（JVM SQLite + Compose 无头 UI 渲染测试）、`org.json` |
| 发布压缩 | Release 构建开启 R8（`isMinifyEnabled = true`、`isShrinkResources = true`）与本地 JKS 签名 |

> 本机离线构建与测试命令（JDK 17 + Gradle 8.9）：  
> `gradle.bat testDebugUnitTest assembleRelease --offline`

---

## 3. 系统分层与模块结构

```mermaid
flowchart TB
    subgraph UI["UI 层 (ui/ + MainActivity)"]
        Main["MainActivity\n四标签 Pager + 动效返回栈 + 底部轻提示 + 系统栏同步"]
        VM["LedgerViewModel\nStateFlow<UiState> + Dispatchers.IO 后台刷新"]
        Tabs["Asset / Ledger / Stats / Profile"]
        Sub["BindingCenter / NotificationSetup / Import / Login\nAddEntryDialog / ReviewBatchDialog / Permissions"]
    end

    subgraph Capture["自动采集层"]
        Notif["notification/\nPaymentNotificationService\nPaymentNotificationParser\nPasswordlessEnricher"]
        A11y["accessibility/\nPaymentAccessibilityService\nPaymentScreenParser\nCheckoutDraftCache / RedPacket / IncomingTracker"]
        Bill["data/BillFileReader\nBillImporter / XlsxReader"]
        Campus["data/school/ + EcardApi\nHttpClient / AesPwd"]
    end

    subgraph Domain["仓库与存储层 (data/)"]
        Repo["LedgerRepository\n三方融合 / 付款方式自动归账 / 内部转账配对 / 余额聚合 / 限流"]
        Matcher["PaymentAccountMatcher\nAutoCategory / TransferMatcher"]
        Backup["BackupManager\nCSV 导出 / AES-256-GCM 加密备份与原子恢复"]
        Db["LedgerDb (进程级共享单例, WAL)\nSQLite v5"]
        Cred["CredentialStore (Keystore AES-GCM)\nLocalAuth (PBKDF2)"]
    end

    Main --> VM
    Tabs --> VM
    Sub --> VM
    VM --> Repo
    Notif -->|"读取草稿 + 礼让/去重入库"| Repo
    A11y -->|"写入草稿 / 确认入库 / 补全"| Repo
    A11y <-->|"60s 内存草稿 + 状态共享"| Notif
    Bill --> Repo
    Campus --> Repo
    Repo --> Matcher
    Repo --> Backup
    Repo --> Db
    Repo --> Cred
```

### 3.1 `data/` 数据与业务核心
- **`LedgerDb.kt`**：SQLite **v5** 封装（v5 新增 `entries.tags` 列）。启用 `WAL` 并发读写，提供 `inTransaction {}` 原子批写入与 `LedgerDb.shared(context)` 进程级单例（按 `applicationContext` 引用隔离，确保主界面、通知服务与无障碍服务共享同一连接，同时不破坏 Robolectric 单测隔离）；内置 SQL 聚合与定向更新（`sumSignedAfter`、`countAfter`、`entriesSince`、`autoEntriesBetween`、`entriesForAccountBetween`、`enrichEntry`、`confirmEntry`、`updateEntryAccount`、`allUnlimited`、`clearLedgerDataForRestore`）。
- **`LedgerRepository.kt`**：统一领域入口，负责：
  - 校园卡登录/网页会话管理、同步限流（`SyncThrottle` + `SyncThrottlePolicy`）、智能增量同步窗口（`recommendedSyncDays`）、卡异常/待圈存状态摘要与流水落库；
  - 微信/支付宝/自定义账户（`AccountType.OTHER`）管理、快照+SQL 聚合余额模型与按付款方式自动归账（含一键重配历史账目）；
  - 三方自动记账静默融合（通知 × 无障碍 × 免密交叉补全 × 官方账单回填）及跨账户去重；
  - 内部转账自动配对与全量重扫（`TransferMatcher`）；
  - 12 大类 50+ 二级分类树（`AutoCategory`）、自定义分类/标签、商户分类与别名本地自学习（支持同步更新历史同名流水）；
  - 每日计划与月度总预算双模式、外观与资产隐私掩码偏好、离线 CSV/加密备份恢复。
- **`PaymentAccountMatcher.kt`**：纯函数付款方式与自定义账户匹配器。标准化 28 家主流银行全称/简称、4 位尾号、卡种（储蓄卡/信用卡）及特殊工具（花呗/余额宝/零钱通/白条/数字人民币等）；严格防错配（不迁移微信零钱/支付宝余额，拒绝银行或尾号冲突及歧义平局）。
- **`BackupManager.kt`**：UTF-8 BOM 标准 CSV 导出 + `.ecardbak` 口令加密全量备份/恢复（PBKDF2-HMAC-SHA256 120,000 轮 + AES-256-GCM + AAD 完整性校验），支持 `MERGE` 与 `REPLACE` 两种原子还原模式，通过严格白名单过滤敏感凭据与日志。
- **`AmountExpression.kt`**：离线四则算式解析器（支持 `+ - * /` 及全角 `× ÷`，供手动记一笔、详情编辑与待确认批处理共用）。
- **`Model.kt`**：核心模型 `Account`、`AccountType`、`EntrySource`、`LedgerEntry`（含 `tags`）、`LocalAccount`、`NotificationLogEntry`、`AutoCategory`、`EntryTags`。
- **`CredentialStore.kt` & `LocalAuth.kt`**：Keystore AES-256-GCM 加密存储校园卡凭据、`WebSession(token, cookieHeader, userAgent)` 以及按服务商 ID 独立隔离的 BYOK 大模型 API Key；PBKDF2-HMAC-SHA256 派生本机锁屏口令哈希（固定耗时校验防用户名枚举）。
- **`GeminiClient.kt` & `GeminiAssistant.kt`**：零新增依赖的双协议多模型 AI 引擎（支持 Google Gemini Interactions API v1 强制 `store=false` 与 DeepSeek / 通义千问 / Kimi / 智谱 GLM / OpenAI 兼容 Chat Completions 协议，带 HTTP 400 自动降级重试与平衡括号 JSON 提取），提供一句话/小票多模态记账解析、自定义时间段+按账户脱敏消费洞察与防幻觉金额转「分」校验。
- **`EcardApi.kt` & `HttpClient.kt` & `AesPwd.kt` & `WebSessionBridge.kt`**：金智 CAS + 新中新一卡通协议实现；跨 Host 3xx 重定向剥离敏感头；深挖流水地点/终端/钱包与 `CardInfo.pendingBalanceCents`；提供轻量 `probeSchool` 连通性探测。
- **`school/`**：`SchoolProfile` / `SchoolRegistry` / `SchoolProfileCodec`（内置 7 所金智 CAS + 新中新高校，其中 `CSU` 标记 `verified = true`，其余 6 所为标准模板；支持用户自定义高校与 JSON 导入导出）、`CampusCardProvider`、`SchoolTime`。
- **`BillFileReader.kt` & `BillImporter.kt` & `XlsxReader.kt`**：支持微信/支付宝 CSV（UTF-8 BOM / GBK 回退）、XLSX 与加密 ZIP，按列名动态映射表头。
- **`ImageStore.kt`**：私有目录导入与按屏宽下采样缓存解码；导入时通过 `ExifInterface` 自动烘焙 EXIF 旋转/镜像方向摆正竖拍照片；提供防越界 `deleteRef` 与 `pruneOrphans` 自动清理孤儿旧图。

### 3.2 `notification/` 通知自动记账与免密补全子系统
- **`PaymentNotificationService.kt`**：继承 `NotificationListenerService`，后台单线程队列 `payment-notif-worker` 异步落库；支持消费 `CheckoutDraftCache`；开启无障碍时对实时支付通知礼让 3.5 秒优先由支付页入账；微信 `[N条]` 合并通知按语义指纹逐笔防重。
- **`PaymentNotificationParser.kt`**：三态解析（`Ignore` / `NeedsReview` / `Parsed` / `ParsedMany`），通过发送方白名单与强支付措辞拦截聊天消息并剔除立减金额。
- **`PasswordlessEnricher.kt`**：免密支付三层离线商户补全（银行/消费通知 ±35 秒事后原地回填 + 微信小程序窗口标题 + 按需单点 `UsageStatsManager` 前台消费 App 识别，绝不申请 `QUERY_ALL_PACKAGES`）。
- **`ListenerState.kt`**：同进程通知服务绑定状态标记。

### 3.3 `accessibility/` 无障碍支付页静默读取子系统（可选增强）
- **`PaymentAccessibilityService.kt`**：仅监听 `com.tencent.mm` 与 `com.eg.android.AlipayGphone`，`canPerformGestures="false"`、`notificationTimeout=20`；后台单线程 `payment-a11y-worker`；硬跳过 `isPassword` 节点；包含 `WechatWindowTracker`、150ms 收银台轻量守护者、`TYPE_WINDOWS_CHANGED` 与 `TYPE_VIEW_TEXT_CHANGED` 捕获。
- **`PaymentScreenParser.kt`**：无 `resource-id` 依赖的纯文本语义解析器，覆盖两阶段收银台草稿（`Draft`）、支付成功页、微信红包/群红包详情页、转账详情页与账单详情页，并对普通聊天界面硬守门。
- **`AccessibilityState.kt`**：同进程连接状态、`ledgerVersion` 实时变更通知流、`CheckoutDraftCache`（60 秒草稿缓存）、`RedPacketSendTracker`（微信发红包状态机）、`WechatIncomingTracker`（Android 16 节点树裁剪 `c=0` 时的 0 元收入待确认兜底）。

### 3.4 `ui/` 界面与交互层
- **`MainActivity.kt`**：单 Activity + 返回栈 + 180ms `AnimatedContent` 二级页侧滑过渡；底部四标签 `HorizontalPager`（流水 / 资产 / 统计 / 我的，默认资产页）+ 随手势 1:1 跟随的底栏顶线；`AkToastBanner` 底部非打断式自动消退轻提示；`WindowCompat` 联动深浅底色状态栏/导航栏图标；`ON_RESUME` 刷新与桌面快捷方式/外部账单锁屏守卫。
- **`LedgerViewModel.kt`**：单一 `StateFlow<UiState>` 驱动全应用；`refresh()` 将全部重型 SQLite 查询迁至 `Dispatchers.IO`（带单调序号防乱序与高频合并，`StateFlow.update` 精准合并派生字段）。
- **`AkDesign.kt` & `Theme.kt` & `AiBrandArt.kt`**：默认明日方舟风格 + **五大 AI 品牌视觉主题套装**（`Gemini 星辉` / `DeepSeek 鲸蓝` / `ChatGPT 极简` / `Claude 暖陶` / `Qwen 紫穹`），7 底色 × 11 主题色就地无闪烁换肤；提供矢量品牌徽记（`BrandEmblem`）与零体积程序化矢量头图（`BrandHeroArt` + `HeroBanner` `BlendMode.DstIn` Alpha 羽化溶解）；显式配置全套 M3 `surfaceContainer*` 与 `surfaceTint = Transparent`。
- **`AiEntryScreen.kt`**：双模式 AI 助手二级页（`智能记账` 支持一句话多笔解析、小票识图与入账前就地微调；`时段账单分析` 支持快捷/自定义起止日期、按账户筛选、自由提问与一键复制报告）。
- **核心页面与工具**：
  - `AssetScreen.kt`：顶部轮换图、总资产悬浮置顶栏（含一键 `¥ ****` 隐私掩码）、可点编辑的今日收支明细、每日/月度预算卡、今日分类占比、可点直达流水的账户明细；
  - `LedgerScreen.kt`：下拉刷新校园卡、日/月/年任意历史跨度日期条、关键词/分类/`#标签`/方向多维筛选、待确认连续批处理入口、批量删除、下滑浮现一键回顶按钮；
  - `StatsScreen.kt` & `Charts.kt`：月度/年度切换、每日/各月支出柱图、近 6/12 月收支双柱对比与展开数额表、一级下钻二级分类占比、标签支出、Top 5 排行、多账户余额趋势折线图；
  - `ProfileScreen.kt`：头像与外观换肤、预算模式、分类与自定义标签管理、CSV 导出与 `.ecardbak` 加密备份/恢复、改密与锁定；
  - `AddEntryDialog.kt` & `ReviewBatchDialog.kt`：贴底单手快捷记账面板（自动聚焦大号数字键盘 + 算式快捷键）与待确认连续卡片批处理向导；
  - `BindingCenterScreen.kt`、`NotificationSetupScreen.kt`、`ImportScreen.kt`、`LoginScreen.kt`、`PermissionsScreen.kt`、`DeviceRomGuide.kt`、`SystemSettingsNavigator.kt`：统一 `AkTopBar` 二级页、分 8 大国产/原生 ROM 动态教学、Android 13+ 受限设置三步指引与 HyperOS 3.0 直达「已下载的应用」跳转。

---

## 4. 关键机制与数据不变式

### 4.1 三方静默融合与跨账户自动归账
1. **收银台草稿 → 支付成功页 / 通知**：收银台（阶段 A）仅暂存 60 秒内存草稿；确认扣款后（阶段 B）消费草稿补全真实商户，并将付款方式写入 `note`（`付款方式：xxx`）与 `payName`。
2. **付款方式自动归账与跨账户防重**：当提取出的付款方式（如 `招商银行储蓄卡(1234)`、`花呗`）唯一命中已启用的自定义账户时，自动归入该账户；通知、无障碍、免密银行线索与官方账单导入的去重窗均同时检索渠道主账户（`wechat`/`alipay`）与已启用自定义账户，防止银行卡归账后被延迟通知重记。
3. **无障碍优先礼让 + 双向原地升级**：开启无障碍时实时通知礼让 3.5 秒；后到一方若信息更具体，通过 `enrichExistingEntry` 原地升级泛称商户、付款方式、归属账户与分类（绝不覆盖用户手动修改）。
4. **待确认自动补全**：0 元 `KIND_NEEDS_REVIEW` 记录可通过无障碍红包/转账页、官方账单导入或连续批处理弹窗原地 `confirmEntry` 补齐金额并联动余额。

### 4.2 账户余额计算模型
- **校园卡（`balanceManual = false`）**：直接使用学校接口同步返回的权威余额。
- **微信 / 支付宝 / 自定义账户（`balanceManual = true`）**：`当前余额 = 快照余额 + SQL SUM(快照时刻之后该账户全部流水 signedCents)`，不受列表 2000 条展示上限截断。

### 4.3 墓碑表防复活（`deleted_orders`）
删除流水时将 `order_id` 写入 `deleted_orders`；后续校园卡同步、重复通知或重复导入账单遇到该单号一律跳过。

---

## 5. 数据库 Schema（SQLite v5）

| 表名 | 用途 | 关键字段 / 约束 |
| :--- | :--- | :--- |
| `entries` | 全部账目流水 | `order_id UNIQUE`, `epoch_millis`, `amount_cents`, `is_income`, `kind`, `merchant`, `pay_name`, `category`, `note`, `account_id`, `source`, `is_transfer`, `transfer_group_id`, `raw_text`, **`tags`**；索引 `idx_entries_epoch`、`idx_entries_account` |
| `accounts` | 多资金账户 | `id PK`, `name`, `type`, `school_id`, `balance_cents`, `balance_manual`, `enabled`, `sort_order` |
| `local_account` | 本机锁屏账号 | 单行约束 `id = 1`, `username`, `password_hash`, `salt`, `iterations` |
| `deleted_orders` | 删除墓碑与已对账单号 | `order_id PK`, `deleted_at` |
| `meta` | 键值配置 | 学校 ID、自定义高校、同步/限流状态、余额快照时刻、自定义账户尾号规则、预算、自定义分类/标签、自学习规则、外观与隐私掩码、白名单与诊断日志 |

---

## 6. 测试体系现状

当前离线自动化单元测试基线（`gradle testDebugUnitTest --offline`）：**439 通过 / 0 失败 / 2 跳过**（`EcardLiveIT` 2 项需真实学校环境变量）。

- **数据与协议**：`LedgerDbTest`、`LedgerRepositoryTest`、`TransferMatcherTest`、`BillImporterTest`、`BillFileReaderTest`、`XlsxReaderTest`、`AutoCategoryTest`、`AesPwdTest`、`CasLoginFormTest`、`CasSessionReuseTest`、`CredentialStoreTest`、`LocalAuthTest`、`LocalAccountTest`、`SyncThrottleTest`、`SyncThrottlePolicyTest`、`SyncPolicyTest`、`SchoolRegistryTest`、`SchoolTimeTest`、`BackupAndCampusEnhancementTest`、`PaymentAccountMatcherTest`、`Group1And2FeaturesTest`、`StatsAndTagFeaturesTest`、`ImageStoreTest`。
- **自动采集**：`PaymentNotificationParserTest`、`PaymentAccessibilityTest`、`PasswordlessEnricherTest`。
- **界面与工具**：`UiRenderTest`（Robolectric Compose 无头渲染）、`LedgerGroupingTest`、`DeviceRomGuideTest`、`LegalDocsTest`。
