# EcardLedger 待办清单（TODO）

> 最后更新：2026-12-09  
> 当前单元测试基线：**439 通过 / 0 失败 / 2 跳过**（`testDebugUnitTest --offline`）

---

## P0：真机实测收尾验证

- [ ] **免密三层离线补全真机验证**：在「我的 → 绑定中心 → 通知权限与自检」按需开启「使用情况访问权限」，实测一笔微信小程序免密 / 美团或拼多多前台免密 / 银行卡快捷支付通知交叉补全。
- [ ] **补充验证**：真机实测微信「账单详情页」在 Android 16 + 微信 8.0.78 上是否暴露节点树（支付宝已确认可读），评估点开凭证页实时回填可行性。

---

## P1：核心记账体验收尾

- [x] **快捷手动记账重做**（[AddEntryDialog.kt](app/src/main/java/com/morchid/ecardledger/ui/AddEntryDialog.kt)、[AmountExpression.kt](app/src/main/java/com/morchid/ecardledger/data/AmountExpression.kt)、[shortcuts.xml](app/src/main/res/xml/shortcuts.xml)）
  - 资产页与流水页右下角悬浮 `+` 入口 + 桌面长按 App Shortcut「快速记一笔」；
  - 金额支持 AA/拼单四则算式（`12.5+6`、`38/2`、全角符号）与快捷运算键和实时预览；
  - 支持历史日期/时间补记、二级分类、支出/收入/内部转账三态（转账一次生成配对两条）、历史商户联想与「保存并继续」。
- [x] **账目全字段编辑、遗留缺陷修复与本地自学习**（[HomeScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/HomeScreen.kt)、[LedgerScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/LedgerScreen.kt)、[LedgerRepository.kt](app/src/main/java/com/morchid/ecardledger/data/LedgerRepository.kt)）
  - 详情弹窗「编辑详情」支持修改金额、收支方向、时间、归属账户、分类与备注；
  - 修复单边手动标记内部转账（`transferGroupId == null`）在详情页无法取消标记的 bug；
  - 实现「商户 → 分类 / 别名」本地自学习映射，支持改名/改分类时一键同步更新历史同名流水，并在后续通知/无障碍/导入/校园卡入账时自动命中。
- [x] **流水页搜索、筛选与任意历史翻阅**（[LedgerScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/LedgerScreen.kt)）
  - 新增关键词搜索（商户/备注/原文/分类/付款方式）、按一级分类与收支/转账类型筛选；
  - 重做 `buildPeriodStrip`：去掉未来日期占位、突破 ±15 天 / ±6 月硬限制，按真实流水跨度自由翻阅历史，并统一改用 `SchoolTime.zoneOf(...)`。
- [x] **首屏动效优化**（[AssetScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/AssetScreen.kt)）：入场动效精简至 1.5s 且仅冷启动首次播放，轻触屏幕可立刻跳过。
- [x] **文本、绑定与分机型教学/权限直达优化**（[DeviceRomGuide.kt](app/src/main/java/com/morchid/ecardledger/ui/DeviceRomGuide.kt)、[SystemSettingsNavigator.kt](app/src/main/java/com/morchid/ecardledger/ui/SystemSettingsNavigator.kt)、[PermissionsScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/PermissionsScreen.kt)、[NotificationSetupScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/NotificationSetupScreen.kt)、[BindingCenterScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/BindingCenterScreen.kt)、[ImportScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/ImportScreen.kt)）
  - 统一润色全应用文案，移除破折号说教与「详见 README / 贴给我 / 噪音样本」等开发者口吻，补齐支付宝与微信双平台官方账单导出步骤；
  - 新增 `DeviceRomGuide` 自动识别小米 HyperOS/MIUI、华为 HarmonyOS/EMUI、荣耀 MagicOS、OPPO/一加 ColorOS、vivo/iQOO OriginOS、三星 One UI、魅族 Flyme 与原生 Android 及 Android 13+ 受限设置状态，动态展示对应系统路径并支持切换品牌；
  - 新增 `SystemSettingsNavigator` 权限精准直达跳转（Android 11+ 通知使用权直达本应用开关页、一键忽略电池优化确认弹窗、带包名使用情况访问、高亮定位无障碍、分品牌自启动直达、一键检查微信/支付宝系统通知）并逐级安全兜底。
- [x] **「待确认」连续卡片批处理**：支持连续卡片式快速补金额/忽略（已在「前端优化 · 阶段 B」通过 [ReviewBatchDialog.kt](app/src/main/java/com/morchid/ecardledger/ui/ReviewBatchDialog.kt) 落地）。

---

## 前端优化路线（视觉统一与交互质感，分阶段推进）

### 阶段 A：视觉统一与排版细节
- [x] **统一 `Ak` 视觉语言与弹窗去紫调**：资产页底部 `AssetsCard` 改用 `AkPanel` 对齐切角与边距；流水行 `EntryRow` 收支色改用 `Ak.Income` / `Ak.Expense`（适配深青暗色底）并补细线分隔；`CategoryPickerDialog` / 确认弹窗与 `Theme.kt` 全套 `surfaceContainer*` 显式设色去除 M3 默认淡紫叠色；`BudgetEditor` 按钮字色改为 `Ak.onAccent`；去掉顶部风景图占位闪现内部文件名。
- [x] **二级页轻度接入 `Ak` 风格**：`BindingCenterScreen`、`NotificationSetupScreen`、`ImportScreen`、`LoginScreen` 统一采用 `AkBackground` + `AkTopBar` 细线顶栏与协调卡片底色，消除与主界面切页割裂感。
- [x] **状态栏与导航栏图标随底色联动**：在 `MainActivity` 通过 `WindowCompat.getInsetsController` 随 `AkBase.isLight` 实时切换浅色/深色系统栏图标，修复暗色底黑字或浅色底白字问题。
- [x] **等宽数字排版（`tnum`）与长文本防裁切**：金额统一启用 `fontFeatureSettings = "tnum"` 竖直对齐小数点；`EntryRow` 与资产页「今日流水」补齐 `maxLines = 1` + `TextOverflow.Ellipsis`。

### 阶段 B：高频交互手感升级
- [x] **底部自动消退 `Ak` 轻提示条**：主界面（流水 / 资产 / 统计）的普通成功提示（`state.message`）改用 2.4s 自动消退轻提示浮层（`AkToastBanner`）替代打断式模态弹窗，报错仍保留明确弹窗提示。
- [x] **首页可交互与资产隐私掩码**：资产页「今日流水」支持点击单条直接弹编辑弹窗、点击“全部流水 / 还有 X 笔”一键跳流水页、点击账户行直达该账户流水；总资产旁新增「隐私掩码（`¥ ****`）」一键切换并本地持久化（同步纳入安全备份白名单）。
- [x] **「待确认」连续卡片批处理**：流水页待确认提示条提供「逐条快速处理」向导弹窗（`ReviewBatchDialog`），连续卡片式快速补金额（支持四则算式）入账、跳过或删除并显示进度条。
- [x] **导航动效与流水页快捷操作**：底部 `AkBottomBar` 顶线随 `HorizontalPager` 滑动进度 1:1 连续跟随；二级页进出增加 180ms 轻快 `AnimatedContent` 侧滑淡入过渡；流水页增加下拉刷新校园卡（`PullToRefreshBox`）与下滑浮现「回顶」小按钮。

### 阶段 C：体验微调与性能收尾
- [x] **手动记一笔面板化**：[AddEntryDialog.kt](app/src/main/java/com/morchid/ecardledger/ui/AddEntryDialog.kt) 调整为贴底全宽面板（顶拉手条 + 自动聚焦大号等宽金额框 + 数字键盘 + 含退格键 `⌫` 的 `Ak` 算式快捷键 + 吸底操作栏），保持 `AddEntryDialogInstrumentedTest` 全量兼容。
- [x] **`ImageStore.kt` 优化**：[ImageStore.kt](app/src/main/java/com/morchid/ecardledger/data/ImageStore.kt) 导入时读取并烘焙 EXIF 旋转/镜像方向（修复竖拍图横倒）；新增安全防越界 `deleteRef` 与 `pruneOrphans`，替换头像或移除/重置轮换图时自动在 IO 线程清理 `filesDir/images/` 孤儿旧图并驱逐内存缓存。
- [x] **切回 App 不掉帧**：[LedgerViewModel.kt](app/src/main/java/com/morchid/ecardledger/ui/LedgerViewModel.kt) 将 `refresh()` 中的全部重型 SQLite 查询（账目、账户聚合余额、今日收支、月度预算、诊断日志等）迁至 `Dispatchers.IO`，配单调序号防乱序与高频合并，并使用 `StateFlow.update` 避免覆盖瞬态提示。

---

## P2：报表统计、预算、多账户与离线备份

- [x] **重做并接入统计页**（[StatsScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/StatsScreen.kt)、[Charts.kt](app/src/main/java/com/morchid/ecardledger/ui/Charts.kt)、[MainActivity.kt](app/src/main/java/com/morchid/ecardledger/MainActivity.kt)）
  - 按 `Ak` 视觉语言重构并接入底部四标签导航（流水 / 资产 / 统计 / 我的）；
  - 支持月度/年度切换、按 `AutoCategory.topLevel` 聚拢一级分类并点击下钻二级明细、近 6/12 个月收支趋势双柱对比图（`DualBarChart`）、支出 Top 5 排行；
  - 升级三大图表可读性：每日/各月支出与收支趋势增加 Y 轴刻度、柱顶数额、点选精确明细及可展开的各月精确数额表；余额趋势升级为带坐标轴、日期标签、面积填充、期初期末与净变化、点选准星及「总资产 / 各账户」切换反推曲线。
- [x] **分类细化与自定义分类/标签系统**（[Model.kt](app/src/main/java/com/morchid/ecardledger/data/Model.kt)、[LedgerDb.kt](app/src/main/java/com/morchid/ecardledger/data/LedgerDb.kt)、[LedgerRepository.kt](app/src/main/java/com/morchid/ecardledger/data/LedgerRepository.kt)、[ProfileScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/ProfileScreen.kt)）
  - 内置分类细化至 12 大类 50+ 子类（新增「生活」「人情」「收入」及细分关键词规则，保持兼容历史数据）；
  - 数据库升级至 v5 新增 `entries.tags` 字段，支持多标签（`#报销`、`#AA` 等）与自定义分类增删，覆盖手动记一笔、账目详情弹窗、流水行展示与 `#标签` 筛选、统计页标签支出汇总及「我的」页统一管理。
- [x] **月度预算体系**：在「我的 → 花费方式」新增「月度总预算」模式（与每日计划/自由支出切换时各自保留已存额度），资产页展示本月剩余与剩余天数日均可用额度。
- [x] **自定义多账户管理与付款方式自动归账**（[PaymentAccountMatcher.kt](app/src/main/java/com/morchid/ecardledger/data/PaymentAccountMatcher.kt)、[BindingCenterScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/BindingCenterScreen.kt)、[LedgerRepository.kt](app/src/main/java/com/morchid/ecardledger/data/LedgerRepository.kt)）：在绑定中心开放 `AccountType.OTHER`（新增/改名/停用/安全删除/余额维护/可选尾号匹配规则），支持按「银行简称/全称 + 4 位尾号 + 卡种」及花呗/余额宝等精准把微信/支付宝银行卡付款自动归入对应自定义账户，全链路跨账户防重并支持一键重配历史账目。
- [x] **数据导出与加密备份/恢复**（[BackupManager.kt](app/src/main/java/com/morchid/ecardledger/data/BackupManager.kt)、[LedgerDb.kt](app/src/main/java/com/morchid/ecardledger/data/LedgerDb.kt)、[LedgerRepository.kt](app/src/main/java/com/morchid/ecardledger/data/LedgerRepository.kt)、[ProfileScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/ProfileScreen.kt)）
  - 支持标准 UTF-8 BOM CSV 全量账单导出（Excel/WPS 打开无乱码，含一二级分类、`#标签`、内部转账、付款方式与备注）；
  - 支持 PBKDF2-HMAC-SHA256 + AES-256-GCM 口令加密全量本地备份（`.ecardbak`）与「合并恢复 / 覆盖恢复」两种原子还原模式，严格过滤登录密码、校园卡凭据、Cookie/Token 与诊断日志。
- [x] **校园卡能力补强**（[SchoolProfile.kt](app/src/main/java/com/morchid/ecardledger/data/school/SchoolProfile.kt)、[EcardApi.kt](app/src/main/java/com/morchid/ecardledger/data/EcardApi.kt)、[BindingCenterScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/BindingCenterScreen.kt)、[LoginScreen.kt](app/src/main/java/com/morchid/ecardledger/ui/LoginScreen.kt)）
  - 内置 7 所「金智 CAS + 新中新」同型高校（中南大学标「已实测」，武汉大学/南京大学/厦门大学/湖南大学/安徽大学/合肥工业大学标「标准模板」并支持一键微调）；
  - 开放自定义院校配置界面（极简双域名套模板 + 可展开高级参数 + 轻量「测试连接」探测 + 剪贴板 JSON 配置导入/分享）；
  - 深挖新中新流水地点/终端/钱包/充值方式写入备注并在 `resume` 为泛称时自动兜底商户名与分类，新增卡冻结/挂失与待圈存余额提示、智能增量同步窗口及「网页登录续签 / 补拉近 1 年历史」入口。

---

## P3：代码健康、清理与发布整理

- [x] **`ImageStore.kt` 优化**：导入图片时读取并应用 EXIF 方向旋转（修复竖拍照片横倒）；替换或移除头像/轮换图时删除 `filesDir/images/` 下的孤儿旧文件（已在前端优化 · 阶段 C 落地）。
- [ ] **代码拆分**：拆分 `LedgerRepository.kt` 与 `LedgerViewModel.kt`（`LedgerViewModel.refresh()` 后台 IO 化已在阶段 C 完成）。
- [ ] **死代码与残留清理（部分完成）**：
  - [ ] 将 `HomeScreen.kt` 中的共享组件（`AssetsCard`、`AccountChips`、`EntryRow`、`CategoryPickerDialog`）拆出至独立文件后删除废弃的 `HomeScreen`；
  - [x] 清理未使用的 `PaymentNotificationParser.CHAT_CHANNEL_IDS` / `isChatChannel`；
  - [x] 清理 `docs/DEVLOG.md` 第 76、149 行残留测试姓名，以及外层工作区目录 `D:\Morchid\Documents\dsh\payment\` 中的临时调试日志与脚本（`log.txt`、`log2.txt`、`t.txt`、`tests.txt`、`u.xml`、`ui.py`）。
- [ ] **Release R8 验证与混淆加固**：真机实测 Release 包导入加密 ZIP 验证 `zip4j` 混淆兼容性，评估在 `proguard-rules.pro` 中对 Release 包裁剪冗余 `Log.d`。
- [x] **Git 提交整理**：按数据存储、自动捕获、前端交互与文档四个主题整理提交并推送至远端 `origin/main`（严格排除签名密钥与本机配置文件）。

---

## 已完成里程碑（供后续上下文快速对齐）

- [x] **Batch 1 — 存储并发、安全与核心缺陷修复（25 文件）**：SQLite WAL + `inTransaction` + `LedgerDb.shared` 进程级单例；余额与统计改走 SQL 聚合解除 2000 条截断；网页登录会话迁入 Keystore AES-256-GCM 并持久化 `User-Agent`；跨 Host 3xx 剥离敏感头；修复 `parseForm` 属性正则与 `parseTurnoverBody` 错误校验；修复 ZIP 内 `README.txt` 误触发密码提示；通知服务后台单线程化 + 合并通知语义指纹去重；换肤不重建导航栈；补全外部导入锁屏守卫与 `onNewIntent`；脱敏测试数据。
- [x] **无障碍支付页静默读取与三方融合基础框架**：新增 `accessibility/` 模块（两阶段草稿缓存、微信/支付宝多页面语义解析、微信发红包状态机、纯静默无浮窗）；实现无障碍 × 通知 × 官方账单导入三方静默去重与详情回填（付款方式写入 `note`）；新增 `MainActivity` `ON_RESUME` 自动刷新；流水行与详情页展示备注与 `· 支付页` 来源；完善无障碍 4 步引导（含 Android 13+ 受限设置与小米防杀指引）并同步更新 `PRIVACY.md`。
- [x] **微信发红包实机闭环、三连重复入账根治、收款待确认兜底与无障碍优先礼让**：降低 `notificationTimeout=20` 并新增 `WechatWindowTracker` + `TYPE_WINDOWS_CHANGED` + 150ms 收银台轻量守护者，解决 Android 16 微信节点树裁剪（`c=0`）与 `TYPE_VIEW_CLICKED` 覆盖 `0.01` 为 `1.00` 的问题；修复自动续费开通通知误生成待确认、`PAY_SUCCESS` 劫持无关待确认及 `[N条]` 合并通知镜像重复导致的三连重记；新增 `WechatIncomingTracker` 方案 1 收入待确认兜底，以及开启无障碍时通知 3.5 秒礼让优先由支付页入账。
- [x] **微信发转账边界加固 + 免密支付三层离线商户补全（方案 1/2/3 方式 A）**：修复 `RemittanceBusiResultUI` 归类、`Draft` 分支漏传 `isTransferCashier`、转账结果页停留 180 秒有效期、多聊天窗口 ID 兼容与 10 秒连发转账防抖；新增 `PasswordlessEnricher.kt` 实现银行 App/短信与消费 App 同时间窗交叉补全（含 ±35 秒事后原地回填）、`AppBrandUI` 微信小程序标题捕获（仅读标题不读树）、按需 `UsageStatsManager` 单点前台消费 App 感知（保持无障碍严格锁定微信/支付宝），并在通知设置页与 `PRIVACY.md` 补齐开关与透明说明。
- [x] **核心记账体验与报表/预算/多账户升级（第 1 组 + 第 2 组）**：上线全字段编辑、单边内部转账取消修复、商户分类/别名自学习（可同步更新历史同名流水）、流水搜索与多维筛选、无未来日期的真实历史跨度日期条、冷启动精简可点跳过入场动效；重构 `Ak` 风格统计页接入主导航四标签（月/年切换、一级聚拢+二级下钻、近 6/12 月收支双柱趋势、支出 Top 5）；升级手动记一笔支持 AA 算式计算、历史补记、二级分类、支出/收入/内部转账三态、悬浮 `+` 与桌面 App Shortcut；新增月度总预算与 `AccountType.OTHER` 自定义多账户管理。
