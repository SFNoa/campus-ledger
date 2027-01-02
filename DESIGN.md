# EcardLedger（我的账本）UI 与动效设计规范及重构总纲

> **版本**：v3.2 平整账簿 × 圆桌冻结字阶 × 呼吸感留白与行动优先定稿（2027-01-02 定稿，承接 v3.0 / v3.1）
> **适用范围**：`EcardLedger/` Android 客户端全应用（4 大主 Tab + 全部弹窗/抽屉 + 全部二级/入口页 + 桌面小组件）
> **上位依据**：[项目行为准则](../AGENTS.md)、[系统架构文档](ARCHITECTURE.md)、[圆桌排版字体字号共识规范](../DESIGN/roundtable/ecardledger_ui.md)、[产品优先去 AI 味约束](../DESIGN/DESIGN_修订版.md)、[设计体系研究与比较](../DESIGN/DESIGN_COMPARISON.md)

---

## 1. 产品定位与核心视觉灵魂

**核心视觉人格：平整连续账簿（Things 3 × Linear × Actual）× 视口单焦点边框预算 × 语义解耦氛围材质主题**

- **视口单焦点边框预算（Viewport Frame Budget ≤ 1）**：封闭边框与卡片的本质是「聚光灯（Attention Frame）」，而非装饰壁纸。任意手机视口内最多允许出现 **0~1 个** 封闭容器（仅留给异常警示、独立交互小组件或独立输入表单）；列表、今日明细、图表段落与设置分组默认直接铺在连续画布上，靠 **宏观/微观留白节奏（组内 `4 / 8 / 12dp` 收紧，跨功能段距 `24 / 32dp` 拉开）**、**明确字重字号阶梯** 与 **Linear 级极细感知分隔线（`0.5dp` 低透明度，按文字左轨内缩对齐）** 组织层级。
- **去无意义小字与行动优先**：删去一切对阅读和完成任务无意义的解释性、引导性、教导性小字（如「调整入口在「我的」」「已排除内部转账」「纯本地离线账号」「管理」等占位右文案）；高频设置与引导页以「账单导入与离线备份（`DataBackupPanel`）」为标杆，直接露出清晰动词按钮，细节与表单按需展开。
- **彻底告别三套语言拼贴与「统一圆角卡片墙」**：废除旧版硬切角/英文副标/霓虹描边，同时终结 v2.1 阶段全员堆叠 `16dp AkPanel` 圆角大卡的视觉疲劳。
- **结构与外观严格解耦**：

```mermaid
flowchart TD
    D["业务数据层 (UiState / 分单位 Long / SQL聚合余额 / 隐私掩码)"] --> IA["结构与交互层 (5槽导航 / 切页优先手势 / 平整账簿流 / 极速两步流抽屉)"]
    IA --> SEM["四类差异表面与语义原语 (画布直铺 / 通栏色带 / 10dp克制焦点块 / 20dp弹层)"]
    SEM --> MAT["氛围材质主题层 (7底色 × 11主题色 / 星空极光 / 暖纸 / 石墨 / 雾白)"]
```

- **主题只改氛围，不扭曲结构**：完整保留 **7 底色 × 11 主题色 = 77 组配色** 与 **5 大 AI 品牌一键套装（Gemini 星云 / DeepSeek 鲸蓝 / ChatGPT 极简 / Claude 暖陶 / Qwen 紫穹）** 以及用户自定义头图；所有文本语义色必须同时在画布底 `Ak.Bg` 与面板底 `Ak.PanelSolid` 上满足 WCAG AA `>= 4.5:1`。

---

## 2. 设计 Token、四类表面、图标与手势动效契约

### 2.1 克制几何圆角与四类差异表面（`ui/Theme.kt`, `ui/AkDesign.kt`）
| 表面 / Token | 数值与形态 | 使用边界（严禁混用） |
| :--- | :--- | :--- |
| **① 画布直铺（`AkSectionHeader` + `AkInsetDivider`）** | `0.dp` 圆角、无边框、直铺 `Ak.Bg` | 默认主力形态：资产页今日流水与账户列表、流水页列表模式、统计页大数字与全部图表/排行段落、「我的」与二级页常规设置分组 |
| **② 通栏微明度色带（`AkTonalBand`）** | `0.dp` 全宽、无左右边、仅上下 `0.5.dp` 发丝线 | 仅用于聚合摘要带（首页今日收入/支出/结余三栏带、流水页当期合计带）；统计页图表读数与洞察保持平整直铺，不再叠灰带 |
| **③ 克制焦点块（`AkFocusBlock` / `AkRadius.card = 10.dp`）** | `10.dp` 利落圆角、极细感知边或语义轻底 | **每屏 ≤ 1 处**：首页合并预算条、流水日历热力网格、二级页独立输入表单或异常提示；禁止用卡片底色包裹展开中的列表子项 |
| **④ 弹层与导航（`AkRadius.sheet = 20.dp`）** | `20.dp` 顶圆角实底表面 | 底部 `ModalBottomSheet`、对话框与浮动导航栏（遵循 Apple HIG Materials：导航与弹层浮起，内容层平整） |
| `AkRadius.control` / `chip` / `pill` | `8.dp` / `6.dp` / `999.dp` | 按钮/输入框/分段控件 `8.dp`，状态标签 `6.dp`，全胶囊仅限进度条与圆形 `+`/头像，不做全员胶囊 |
| 结构细线 `Ak.Line` | `0.5.dp`，浅色 `7%–10%` / 暗色 `8%–12%` | 「结构被感知而非被看见」；输入框静止描边 `Ak.restingOutline` 独立维持 `3.05:1` 非文本对比度 |

### 2.2 色彩对比度与数据色板（WCAG AA 硬契约）
- **77 组双底色对比度**：所有 `AkBase × AkAccent` 组合必须通过 `StatsProUiTest.fixedPaletteContrastAndMaterialRoles`——主/次/弱/语义/主题文本必须同时在 `Ak.Bg`（平整画布）与 `Ak.PanelSolid`（弹层表面）满足 `alpha = 1f` 且对比度 `>= 4.5:1`，静止输入框描边 `Ak.restingOutline` 保持在 `3.0..3.2`。
- **高饱和品牌色纯白文字调优**（消除黑字压紫/陶土底割裂）：
  - `GEMINI` `#6D4DFF` + `#FFFFFF`（~5.05:1）
  - `DEEPSEEK` `#3B5BF5` + `#FFFFFF`（~5.25:1）
  - `CHATGPT` `#0B7D61` + `#FFFFFF`（~5.10:1）
  - `CLAUDE` `#B85435` + `#FFFFFF`（~4.82:1）
- **主题和谐图表色板（`AkChartPalette`）**：按 `CLAUDE`（暖色陶土/赭黄/鼠尾草系）、暗色（星云/深青/石墨柔和发光系）、浅色（雾白/纯白低噪明快系）自动切换 8 色，供分类图标徽章与统计图表共用。
- **金额排版与 8 档冻结字阶规范（`ui/AkTypography.kt`, `ui/AkAmount.kt`）**：
  - **8 档语义字阶（`AkTypography` 注入 `MaterialTheme` 唯一事实来源）**：彻底清零 `9sp`/`10sp` 与全部屏幕/组件硬编码 `.sp`（CI 源码单测守门）；`displayAmount(34/42sp, 宽度夹至 28/36sp)`、`summaryAmount(20/28sp)`、`sectionTitle/titleBar(17/24sp)`、`rowAmount(16/22sp)`、`bodyStrong(15/22sp)`、`body/control(14/21sp)`、`meta/metaStrong(12/18sp)`、`micro(11/16sp 仅限 Canvas 坐标轴)`；全站显式 `PlatformTextStyle(includeFontPadding = false)` 与 `LineHeightStyle(Center, None)`；中文严禁负字距；严格 6 档 4dp 网格留白（`AkSpace`: `4 / 8 / 12 / 16 / 24 / 32dp`，组内紧、跨段疏）。
  - **单一财务金额组件 `AkFormattedAmount`**：符号前置、真数学减号 `U+2212`（`−`）、全模式千分位、`¥` 后无空格、`Long.MIN_VALUE` 安全格式化（`−¥92,233,720,368,547,758.08`）、隐私掩码构建前拦截零泄露、统一人民币 TalkBack 语义；总资产 Hero 采用 `0.7x` 同基线 `¥` + 经 `TextMeasurer` 跨字重对齐门禁校验的 `Medium` 小数；密集交易行（首页「今日流水」与流水页明细）共用方案 2B（不重复 `¥`、长商户+长金额+勾选框自动将金额折至下一行靠右不截断）。
  - **字体两阶段落地（Phase 2 已启用）**：中文正文/标题/商户名坚持原生系统 CJK（`FontFamily.Default`），中数同行混排（如预算条「还剩 / 超支」）显式隔离中文前缀为系统字；数字与金额全面接入开源 DIN 1451 风格离线子集 **`AkNumSans`**（派生自 DINish v4.007，5 档静态字重合计 `58.64 KB`，全字重 `tnum` 等宽槽宽锁死 `0.512 em` / 差值 `0`，已按 SIL OFL 1.1 去 RFN 重命名并随包附 `assets/licenses/AkNumSans-OFL.txt`），与 MiSans / 思源黑体 / 苹方直挺骨骼高度协调；Canvas 图表刻度与柱顶同步使用 `AkNumSans`，双柱图选中胶囊采用防重叠成对排版且仅标注选中月。

### 2.3 零依赖自绘矢量图标库（`ui/AppIcons.kt`）
- **工程原则**：纯 Compose `ImageVector.Builder` 自绘，**零新增 Gradle 依赖**，保障 `--offline` 构建 100% 通过。
- **统一风格**：`24dp` 视口、`1.75f` 线宽、`StrokeCap.Round` + `StrokeJoin.Round`（彻底取代 `›`、`▲`、`▾`、`×`、`↑`、`✦`、`✅`、`⚠️`、`⏳`、`↳` 等 Unicode 字符）。
- **分类微图标徽章（`CategoryIconBadge`）**：完整覆盖 `AutoCategory.TREE` 全部 12 个一级分类（餐饮、购物、交通、生活、洗浴、学习、娱乐、医疗、人情、充值、收入、其他），自动合成淡色圆角方底（`8.dp`）+ 对比度达标的同类色图标。

### 2.4 物理动效与手势优先级契约（`ui/MotionTokens.kt`, `Charts.kt`, `LedgerScreen.kt`）
- **切页手势绝对优先（HorizontalPager First）**：
  - **流水页禁止任何横向滑动删除**：彻底移除 `SwipeToDismissBox`，杜绝拦截 `HorizontalPager` 切页；单条删除走点进详情抽屉，多条删除走批量模式；
  - **统计图表采用「单击直选 + 长按后横拖擦洗」**：普通左右滑动 100% 透传给 `HorizontalPager`；单击任意柱子/折线点直接切换读数，长按触发 `LongPress` 震动后进入连续拖拽擦洗与 `TextHandleMove` 触觉刻度。
- **Spatial vs Effects 分离与减弱动画感知**：`SpatialFast` / `SpatialStandard` / `SpatialGentle` 弹簧仅用于位置/展开/图表生长，`EffectsFast` / `EffectsStandard` 缓动仅用于透明度/颜色；监听 `ANIMATOR_DURATION_SCALE == 0f` 自动退化；`RealAmountText` 仅展示真实确认金额，绝不伪造中间数值。

---

## 3. 全局导航与各页面架构规范

### 3.1 全局导航壳与转场（`MainActivity.kt`）
- **底部 5 槽一体化导航（`AkBottomBar`）**：`流水 | 资产 | [+] | 统计 | 我的`。
  - 「22dp 矢量图标 + `12sp` 单行中文（`AkType.meta`）」+ 柔和主题色选中底（`8.dp`）+ 图标弹性微跃；
  - 居中主色 `+` 按钮（`>= 48dp` 触区、`10.dp` 利落圆角裁切波纹）：**单击**打开手动记一笔，**长按**直达 AI 记一笔。
- **二级页视差推拉转场**：前进时新页右滑淡入，底层主页同步微缩至 `0.97f` 并轻轻左移淡暗；返回时反向还原。
- **顶部头图克制化**：**仅资产首页**保留氛围头图；流水、统计、我的取消重复 `HeroBanner`。

### 3.2 资产首页（`AssetScreen.kt` + `HomeScreen.kt#AssetsCard`）— 账簿优先 · 节奏压缩
- **顶部总资产舞台（直铺画布）**：有图时展示全出血溶入状态栏的视差 `HeroBanner` 平滑溶入 `Ak.Bg`；紧接 `总资产` 与隐私切换同行、`displayAmount(34/42sp)` 等宽总资产、`4dp` 账户同步副文，上滑后顶部淡入不透底吸顶总资产栏。
- **今日收支通栏带（`AkTonalBand`）**：全宽三栏等宽左对齐展示「今日收入 / 今日支出 / 今日结余」（窄屏大字按 `TextMeasurer` 切换三行键值），无外框卡片。
- **今日流水（直铺画布）**：`AkSectionHeader("今日流水", trailing = "全部流水 ›")` 下直接列出最多 6 笔今日明细，左置 `38dp` 分类徽章、右对齐方案 2B 等宽金额、行间 `0.5.dp` 内缩 `66dp` 细线。
- **合并紧凑预算带（本页唯一克制焦点块）+ 今日分类单行彩条**：月度预算/省钱计划收拢为单条紧凑 `AkFocusBlock` 进度带（去除「调整入口在「我的」」等引导小字）；「今日分类占比」改为无框单行多色分段进度条 + 精简图例，**今日 0 支出时自动隐藏**；区块间以 `AkSpace.xxl (32dp)` 拉开归属。
- **我的账户（直铺画布）**：无框分段标题 + 全宽平整账户行，点击直达对应账户流水。

### 3.3 流水页（`LedgerScreen.kt` + `HomeScreen.kt#EntryRow`）— 纯纸面账簿 · 零横滑冲突
- **2 层上下文头栏**：第 1 行「列表 | 日历」+ 搜索/批量/同步；第 2 层将周期筛选与账户筛选分行并保持 `AkSpace.md (12dp)` 呼吸间距，日历模式隐藏周期芯片；移除「已排除内部转账」及行内账单读取来源/付款方式杂讯。
- **通栏当期合计带（`AkTonalBand`）**：无缝贴合筛选栏下方的通栏微明度汇总带，保留完整人民币 TalkBack 语义。
- **0 边框连续明细 + 纯净日历块**：列表模式全屏 0 封闭框、**完全移除横滑删除**；日历模式按方案 A（`360dp` 7×48dp 零间距热力网格 / `320dp` 只读概览 + 48dp 可点日期列表），下方当日流水直铺画布。

### 3.4 「极速两步流」记一笔与收据风详情抽屉（`AddEntryDialog.kt`, `HomeScreen.kt#CategoryPickerDialog`, `ReviewBatchDialog.kt`）
- 保持 `20.dp` 顶圆角 `ModalBottomSheet`、语义色动态联动（支出红 / 收入绿 / 转账主题色）、`displayAmount(34/42sp)` 无框金额、置底固定单行元信息胶囊（精简「备注」「标签」短标签，点开商户/备注自动收起内置键盘）与 `4×4` 单手算式键盘；详情抽屉采用收据回执摘要 + 快捷操作流；待确认批处理保留 `AnimatedContent` 推进。

### 3.5 统计页与四大交互图表（`StatsScreen.kt`, `Charts.kt`）— 报告式平整长流
- **单行周期头栏 + 无框大数字汇总**：`月度 | 年度` + `‹ yyyy年M月 ›` + `AI 助手`（窄屏自动收纳为两行并保留四位年份）；当期支出/收入/结余复用 `AkSummaryColumns` 直接铺画布，下方紧接同比/餐饮占比副行。
- **全平无框图表、扁平展开分类与长流节奏**：每日/各月支出柱图、居中 `172.dp` 交互圆环 + 唯一分类排行、标签支出、6/12 月收支趋势、余额曲线、日均与消费极值、以及底部 AI 消费点评**全部去卡片化并拆除 `AkTonalBand` 灰带与 6 道通栏 `AkLine()`**，改以 `AkSpace.xxl (32dp)` 跨段落留白与 `AkSectionHeader` 建立报刊级节奏；**分类占比点开某一级分类时严禁铺卡片底色**，直接平铺画布并以 `40.dp` 左缩进 + `2.dp` 分类色竖向引导条表达归属。
- **零冲突图表交互**：四大图表保持周期弹簧生长动画；横向坐标图全部改为「单击直选 + 长按震动后横拖擦洗」。

### 3.6 我的页、7 个二级/入口页与桌面小组件 — 行动优先与文字轨对齐
- **我的页（`ProfileScreen.kt`）**：无装饰圆形头像（`CircleShape` + 语义标签），删去「纯本地离线账号」及行右「管理」「导入 / CSV / 加密」「本机锁屏」等占位小字；设置按归属拆分为 **「记账与预算 / 外观与智能 / 数据与安全」** 3 组，组间 `AkSpace.xxl (32dp)`，组内行间 `AkInsetDivider` 与 4 通道状态圆点严格对齐 `32.dp` 文字左轨。
- **行动优先子页面（以 `DataBackupPanel` 为标杆）**：
  - `NotificationSetupScreen` 摒弃嵌套步骤折叠，改为顶部进度 + 品牌切换 → `32dp` → 3 个直见核心权限操作块（通知使用权 / 支付页无障碍读取 / 后台保活，`FlowRow` 清晰动词按钮；Android 13+ 受限设置仅未开启时以 `2.dp` 竖线缩进呈现）→ `32dp` → 2 个折叠排查行；
  - `ImportScreen` 顶部直给「选择账单文件 / 打开微信 / 打开支付宝」动作，`32dp` 下方附精简 3 步导出指引；
  - `BindingCenterScreen`、`PermissionsScreen`、`AiEntryScreen`、`LocalAuthScreen`、`LoginScreen` 一律拆掉通栏横线、灰底说明框与重复说教小字，以 `32dp` 段距区分归属。
- **桌面小组件（`widget_ledger.xml`）**：保持克制圆角与清晰视觉层级。

---

## 4. 不可逾越的红线与单测约束

1. **纯离线零依赖**：绝不新增联网依赖；每次交付必须通过 `gradle.bat testDebugUnitTest --offline`（0 失败）。
2. **隐私与采集边界**：无悬浮窗、不申请 `SYSTEM_ALERT_WINDOW`、无障碍保持 `canPerformGestures="false"` 与硬跳过 `isPassword`、全进程共享 `LedgerDb.shared(context)`、隐藏余额时视觉树与语义树零泄露。
3. **关键 UI 测试守门**：
   - `PermissionsScreen` 按钮必须严格保持 `onAllNodesWithText("去开启").assertCountEquals(2)`（无障碍按钮继续用 `"去开启无障碍"`）；
   - `StatsProUiTest.fixedPaletteContrastAndMaterialRoles`（77 组双底色 `Bg` & `PanelSolid` 对比度 + 暗色 `LocalContentColor` + Claude 暖陶色板）必须 100% 通过；
   - `UiRenderTest` 明确守护流水页横滑**绝不触发删除**。

---

## 5. 重构里程碑与验收台账

| 阶段 | 核心交付范围 | 当前状态 | 验收证据 |
| :--- | :--- | :--- | :--- |
| **阶段 1–3（v2.1 基础重构）** | 零依赖 `AppIcons` + `MotionTokens` + 5 槽导航 + 视差推拉 + 极速两步流抽屉 + 4 大交互图表 + 77 组双色板修复与暗色文本修复 | **已完成并验收** | 离线全量单测 `511` 项（`509` 通过 / `0` 失败 / `2` 跳过）；36 张 320/360dp 实图 0 P0 / 0 P1 |
| **阶段 4（v3.0 平整账簿与手势去冲突）** | 彻底删除流水页 `SwipeToDismissBox`；图表升级为「单击 + 长按后横拖」；全 App 贯彻「视口单焦点边框预算 ≤ 1」与四类差异表面（收紧 `10/8/6/20dp` 圆角、Linear 级极细感知分隔线、拆掉资产 5 叠卡 / 统计 8 叠卡 / 流水吸顶卡 / 我的与 7 二级页卡片墙）；77 组对比度扩展至 `Bg` & `PanelSolid` 双底校验 | **已完成并验收通过** | 离线全量单测 `511` 项（`509` 通过 / `0` 失败 / `2` 跳过，含 `HorizontalPager` 流水横滑不误删与 77 组双底色对比度回归）；`git diff --check` 退出 0；36 张 v3.0 实图（`docs/qa/v3-flat-ledger/`）经独立视觉审计复验 **0 P0 / 0 P1** |
| **阶段 5（v3.1 圆桌排版/字体/字号冻结重构）** | 落地 `AkTypography`（8 档冻结字阶注入 `MaterialTheme`）+ `AkSpace` + `AkFormattedAmount`（真减号 `U+2212`、千分位、`¥` 无空格、`Long.MIN_VALUE` 安全、Hero `0.7x` 基线 `¥` 与跨字重小数门禁、方案 2B 统一今日流水与流水页、长商户自动折行、RMB 无障碍语义）；清零全站 363 处硬编码 `.sp`（CI 单测守门）；共享 `AkSummaryColumns` 三栏等宽左对齐 + `TextMeasurer` 三行键值防崩；统计顶栏四位年份两行回落；AI 洞察先结论后折叠依据；日历热力图方案 A | **已完成并验收** | `TypographyAndAmountContractTest` + 全量离线单测 `519` 项（`517` 通过 / `0` 失败 / `2` 跳过）+ 多视口实图审计通过 |
| **阶段 6（v3.2 去小字、6 档留白节奏与行动优先重构）** | 扩展 `AkSpace.xxl = 32dp`；全面贯彻「去无意义小字 + 组内紧/跨段疏」：统计页移除展开分类卡片底色（改为 `40dp` 缩进 + `2dp` 色条）、拆除 3 处灰带与 AI 卡片框及 6 道通栏线；我的页改 `CircleShape` 头像、3 功能分组 `32dp` 段距与 `32dp` 文字轨对齐；以 `DataBackupPanel` 为标杆重写 `NotificationSetupScreen`（-286 行扁平 3 块直操）、`ImportScreen`、`BindingCenterScreen`、`PermissionsScreen`、`AiEntryScreen`，同步扫尾首页/流水/记一笔残留小字 | **已完成并真机验证** | 全量离线单测 `519` 项（`517` 通过 / `0` 失败 / `2` 跳过）；`assembleRelease` / `assembleDebug` 零告警通过；真机 `f6642cdd` 覆盖安装且无障碍自动重连 |
| **阶段 7（v3.2 Phase 2 DIN 系数字字体与双柱图修复）** | 接入开源 DINish v4.007 派生的 5 档静态数字子集 `AkNumSans`（合计 `58.64 KB`，全字重 `tnum` 槽宽 `0.512 em` / 差值 `0`，SIL OFL 1.1 合规附许可），覆盖全部金额与 Canvas 图表刻度；隔离预算条「还剩/超支」中数混排与「金额待确认」走原生 CJK；修复 `DualBarChart` 选中双胶囊重叠（`layoutDualCalloutPair` 保证 `≥ 4dp` 净空与齐平基线）及未选中月残留孤立数字（如 `2k`） | **已完成并真机验收** | 全量离线单测 `521` 项（`519` 通过 / `0` 失败 / `2` 跳过）；Release 包 `2.52 MB`；真机 `f6642cdd` 实测视觉协调通过 |
