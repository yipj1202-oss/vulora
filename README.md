# vulora

个人离线 Android 账本，使用 MYR 和马来西亚时区。应用名和橙色狐狸图标来自用户。第一次打开是空账本。

## 开始使用

1. 在概览添加账户。内置 Maybank Savings、Public Bank 学费账户、MAE Wallet、MAE Tabung、Ryt Bank、Ryt Save Pocket、TNG eWallet、TNG GO+ 和 Cash 模板，也可自定义账户。Public Bank 可手动记账，也可单独启用刷卡短信识别。
2. 点「记一笔」添加支出、收入、退款、利息或内部转账。两边都属于你的转账只填一次。实际余额有差额时，从账户菜单选择「校准余额」。
3. 概览的「每日消费」可查看今天或其他日期的已入账支出与笔数。不计内部转账、退款、收入、余额校准或待确认。流水页可按账户、日期范围、分类和关键词查询。学费可选「教育」或 Public Bank 学费账户，账单可选「账单」。收付款方可按备注搜索。收支报告汇总筛选结果。
4. 在「设置 → 通知记账」允许读取银行通知，按 App 启用并选择对应账户。确认时优先预选已绑定的账户，未绑定时只预选唯一名称匹配。可开启「直接入账」，也可选择是否把明确的汇款按支出或收入直接入账。常在自己的账户之间转账时，保留汇款待确认，便于把金额相同、方向相反的候选合并成内部转账。
5. 在「设置 → 通知记账」开启「记账提醒」，系统通知显示来源、金额和处理结果。补读旧通知时，识别结果进待确认且不弹提醒。v0.3.0 起新自动入账的流水可从编辑弹窗撤销，撤销后回到待确认。检测到疑似自有账户互转时，可以查看转出和转入账户后合并，也可以单独入账。
6. 通知没出现时，在「通知记账」检查系统监听是否已连接、对应 App 是否启用了处理。可重读仍在通知栏的最近 24 小时通知。每个来源显示本次运行最近读到的时间和处理结果，诊断信息不保存通知原文。监听尚未连接时可请求 Android 重新连接。
7. 在概览点账户 →「每日利息」，设定年利率、生效日和 1–365 天。每天按账面余额估算，按当年 365 或 366 天折算，未来日期沿用最后已知余额。账户显示「含预估利息」：账面余额加上截至今日尚未入账的累计估算。同账户在估算开始日起记入的实际利息会从累计估算中扣除，以免次日到账时重复显示。估算不计入实际余额或收入，实际到账记为「利息」流水。Ryt 和 Tabung 可以分账户设置，本人账户之间使用「内部转账」登记，以同步扣减原账户余额。TNG GO+ 可查看手动登记的实际收益。

首页显示本地账面余额。通知服务连接时也会补读通知栏里最近 24 小时仍可读取的通知，符合规则的旧通知进入「待确认」。实际通知格式、哪些字段可读、ColorOS 后台行为都需要在用户的 OPPO 手机验证。银行余额、历史交易、股票和 EPF 不接外部接口。

### 通知措辞来源

- **Public Bank 刷卡短信**：识别 PBB/PIBB 的已完成刷卡格式，跳过短信服务前缀 RM0。使用现有 Android 通知监听，只匹配系统默认短信应用（[Android API 参考](https://developer.android.com/reference/android/provider/Telephony.Sms#getDefaultSmsPackage(android.content.Context))），不新增短信读取权限、第三方依赖或联网同步。候选只进待确认；不存卡号或短信原文。回归测试使用合成数据，仍需验证 OPPO 的短信通知是否提供完整正文。

- **TNG eWallet**：中文商户扣款提示和「汇款成功」「已成功汇款到」和「已收到 RM … 来自 … 用于资金转账」来自脱敏后的真机样式。英文转出通知参照 [Duitful 的 TNG 修复记录](https://www.duitful.app/changelog/)，英文收款的付款方在金额前的写法来自 [TNG 官方薪资入账手册第 11 页](https://www.tngdigital.com.my/assets/images/foreign-worker-salary-account-guide.pdf#page=11)。回归测试使用替换后的金额和名称。识别为商户扣款且商户为 EV2 OTA Reload 的实体交通卡充值归「交通」支出，钱包充值不套用此分类；实际充值通知仍待真机核验。
- **Maybank / MAE**：[Maybank 的交易提醒说明](https://www.maybank2u.com.my/iwov-resources/pdf/personal/announcement/2021/sms-alert-termination_faq.pdf)确认银行卡交易提醒。[Secure2u 说明](https://www.maybank2u.com.my/maybank2u/malaysia/en/personal/announcements/2022/october/secure2u-enforcement.page)确认转账授权会单独推送，这类授权提示会过滤。Scan & Pay 已完成商户支付依据真机通知措辞添加识别，测试仅使用合成金额和店名；上线后仍需真机验证。Funds Received 的无付款方入账提示只进入待确认，避免将自己的转账自动算作收入。
- **Ryt Bank**：[DuitNow 条款](https://rytbank.my/duitnow-terms-and-conditions/)确认成功、失败和拒绝状态可能通过推送发送。[Ryt Groups 的说明](https://support.rytbank.my/articles/60146195503513)指出仅标记为已付款也可能通知，所以英文的这类提示会过滤。尚未找到普通转账的完整公开通知样例。

## 备份与隐私

- 账本和通知识别在本机运行。联网用于检查和下载公开的 GitHub Releases。只处理用户启用的通知来源，忽略常见验证码与批准请求关键字。通知原文只用于即时解析。
- 默认导出密码加密备份。也可导入、导出本应用格式的 CSV 或 JSON。两种明文格式均包含账户与流水。CSV 首行字段为版本标识和固定列，金额使用整数 sen。
- 导入会检查格式、账户引用和交易字段，再原子替换账户与流水。导入前的账本用 Android Keystore 管理的密钥加密，保留一个本机回退副本。
- 可选生物识别应用锁并允许通过系统屏幕锁解锁。账本数据库使用应用私有存储。可移机的加密备份使用标准库提供的 AES-GCM 和 PBKDF2-HMAC-SHA256。
- 打开应用会限频检查新版，也可从「设置 → 应用更新」手动检查，或打开 GitHub 下载。应用内下载会核对发布摘要、应用 ID、版本和签名，再打开 Android 的安装确认。正式发布的 APK 延续同一应用 ID 和签名历史，升级时保留设备上的账户、流水和设置。

## v0.3.5 交互细节

- 每日消费沿手指平移，并同步显示相邻日期；未达到切日阈值时弹回。
- 浅深主题从触点做圆形揭示。两层都是真实的界面绘制，旧帧只留在内存，新界面只裁切、不缩放。系统关闭动画时立即切换。
- 每日对账默认折叠，摘要显示需核对数量。展开和收起让内容、容器和箭头同步，不变更流水。

## v0.3.4 界面与对账

- 在「设置 → 外观」手动切换奶油浅色或暖炭深色；也可恢复跟随系统。保留原狐狸标志，主要按钮有轻按压回弹，底栏页面为淡入与小幅位移。
- 「概览 → 每日消费」按马来西亚日期区分待确认、未识别及疑似重复。同账户同日同金额且方向一致时只提醒，不会合并或删除已有流水。
- 未识别通知只在已启用来源和符合交易线索时保存时间、来源及可辨金额；未收到的通知无法显示。TNG 收款补充的是 App 通知格式，没有新增短信读取权限。无新依赖。

## 构建

需要 JDK 17、Android SDK 34 与 Build Tools 34.0.0。可以用 Android Studio 打开本目录，也可以设置 `ANDROID_HOME` 后用以下命令构建和测试。

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

项目使用 Gradle 8.7、AGP 8.5.2、Kotlin 1.9.24、Compose Material 3、协程和 Room。APK 在 `app/build/outputs/apk/debug/`。应用支持 Android 11 及以上。

GitHub 发布包通过 `scripts/package-update.ps1` 签名。发布前将 `versionCode` 递增，使用与 v0.1.1、v0.2.0 一致的本地签名密钥。v0.2.1 起的已发布 APK 本身含有签名历史，可同时作为脚本的 `-PreviousApk` 和 `-SigningLineage` 参数。脚本检查应用 ID、版本号以及首版和当前签名证书，密钥文件保存在发布机器上。

## v0.1.0 验证记录

- 7 项单元测试通过，覆盖精确金额、内部转账、通知识别与去重、CSV 和加密备份。
- 在 Android API 37 手机模拟器安装并启动最终 APK，验证五个账户、支出与内部转账、通知服务授权、深色主题和 130% 字体大小。使用模拟账本完成加密备份导出、导入和本机回退。
- 待在 OPPO 上验证三家金融 App 的通知内容、ColorOS 后台表现和生物识别。

## GitHub 参考与决策

- 更新机制参考 GPL-3.0、基于 Flutter 的 [Obtainium](https://github.com/ImranR98/Obtainium) 及其 [发行记录](https://github.com/ImranR98/Obtainium/releases)。该项目的 [安装确认讨论](https://github.com/ImranR98/Obtainium/discussions/3493)记录了不同安装来源触发系统确认的差异。vulora 仅使用 [GitHub Releases API](https://docs.github.com/en/rest/releases/releases#get-the-latest-release) 和 Android 公开 API 实现单仓库下载及完整性校验。
- 应用优先用 GitHub 最新正式版附带的 `update.json` 检查更新，不依赖 REST API 的匿名请求额度；找不到有效清单时再尝试 API。发布时同时上传 `update.json`，字段为 `version`、`size`（APK 字节数）和 `sha256`（小写十六进制）。APK 仍须通过哈希、包名、版本和签名验证。
- 查阅 MIT 许可的 [Actual Budget](https://github.com/actualbudget/actual) 和其[转账日期修复记录](https://actualbudget.org/docs/releases/)。vulora 沿用本地 Room 的单笔双账户转账，避免配对后一边被修改。利息估算直接使用现有流水和整数余额，未增加计算库。

- 记账提醒沿用 Android 提供的通知渠道和权限机制。参考 Apache 2.0 的 [Now in Android](https://github.com/android/nowinandroid) 的通知权限声明，以及 [Android 通知权限说明](https://developer.android.com/develop/ui/compose/notifications/notification-permission)。使用现有 Android API，无需增加依赖。
- 授权和监听连接是不同状态。根据 [Android 通知监听文档](https://developer.android.com/reference/kotlin/android/service/notification/NotificationListenerService)，补读只在连接后进行，已授权但尚未连接时通过 `requestRebind` 请求重连。

- 底栏换页采用 Compose 的交叉淡入淡出，弹窗沿用 Material 3 和 Android 窗口动画。参考 [Google Compose Samples](https://github.com/android/compose-samples) 的 Compose 动画、依赖和近期发布记录（Apache 2.0），保留项目现有 Compose 版本。上游 [预测性返回变更](https://github.com/android/compose-samples/pull/1598) 涉及导航栈，本项目保留现有返回行为。

- 参照 Google 的 Compose 单 Activity、Room 数据层和 ViewModel 状态边界。依赖直接使用 AndroidX。此处的个人账本只需一个应用模块，无需照搬示例的远端仓库和依赖注入框架。[Android Architecture Samples](https://github.com/android/architecture-samples) · [Now in Android 的 Apache 2.0 许可证](https://github.com/android/nowinandroid/blob/main/LICENSE)
- 查阅了 Paisa 的版本记录、依赖和 MIT 许可证。参考其「通知先进候选列表、确认后改余额」与「备份先验证再恢复」的做法。其数据层使用 Isar，应用主体是 Flutter/Dart，因此采用其流程，原生实现留在 Kotlin 与 Room 里。Paisa 的公开 issue 检索未找到可核实的 MAE、TNG 或 Ryt 格式证据。[Paisa](https://github.com/iamtgiri/paisa) · [依赖](https://github.com/iamtgiri/paisa/blob/main/pubspec.yaml) · [版本记录](https://github.com/iamtgiri/paisa/blob/main/CHANGELOG.md) · [许可证](https://github.com/iamtgiri/paisa/blob/main/LICENSE)
- 转账识别继续采用 Paisa 的通知候选与人工确认路线；该项目 2026-09 的维护提交还专门修复了交易参考号和借贷方向分类。为避免误把给他人的转账记为内部互转，本版加入交易对象提取、配对失败时按外部收支记账的规则。仅采用经过说明的产品思路，不复制其 Flutter/Isar 实现或引入依赖；公开 issue 检索没有发现与该行为直接相关的未解决问题。[Paisa 最近维护提交](https://github.com/iamtgiri/paisa/commit/a9707f37c80b217804446902d9b7612ee03bfbd5) · [MIT 许可证](https://github.com/iamtgiri/paisa/blob/main/LICENSE)
- 查阅通知回调重复路径的报告，过滤通知组摘要，优先使用交易编号作为去重依据，并限制自动入账条件。启用系统通知访问后仍可能收到删减过的通知。[通知监听重复路径 issue](https://github.com/openclaw/openclaw/issues/48516) · [Android 对敏感通知的限制](https://developer.android.com/about/versions/15/behavior-changes-all#otp-redaction)
- Windows 上已有 Room 处理器与 KAPT 组合的缓存。KSP issue 也记录过 Windows 重跑文件锁问题，本版使用现有匹配的工具链。[KSP issue #2774](https://github.com/google/ksp/issues/2774)
- 参考 Apache Commons CSV 的标准引号行为，离线依赖缓存中没有该库。本版的 CSV 读取器限于 vulora 的固定交换格式，并测试双引号、换行、中文与公式前缀的往返。加密使用 Android 与 JCA 提供的接口，未引入其他密码库。[Commons CSV](https://github.com/apache/commons-csv) · [Android Keystore](https://developer.android.com/privacy-and-security/keystore)
