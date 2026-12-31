# 多平台成就与游玩记录的社区实现核查

核对日期为 2026-12-31。范围为纯客户端、五端共用数据定义、不新增依赖。下文按源码可见的能力、运行验证、仍需授权的部分区分。当前 Momently 已集成 Steam Web API，本轮只做独立的文件解析实验，未开放其他平台的同步入口。

**优先解决 PSN 奖杯和 Switch 记录的导入。** 有 Playnite 导出的用户可一次带入多个平台的成就。没有导出的用户仍能独立使用 Momently，不要求安装 Playnite、Legendary、nxapi，应用也不调用这些程序。希望直接登录拉取的用户，优先支持有个人 API 的 RetroAchievements。Switch 适合做累计时长和按日统计。

## 1. 社区做到了什么

|来源|已经核实的能力|Momently 建议与边界|
|---|---|---|
|PSN|[psn-api v2.18.1](https://github.com/achievements-app/psn-api/releases/tag/v2.18.1) 有[奖杯集分页](https://github.com/achievements-app/psn-api/blob/1e9d9a806fcd884a4ddee8086bfe92594611da9f/src/trophy/user/getUserTitles.ts)、[定义](https://github.com/achievements-app/psn-api/blob/1e9d9a806fcd884a4ddee8086bfe92594611da9f/src/trophy/title/getTitleTrophies.ts)、[玩家进度](https://github.com/achievements-app/psn-api/blob/1e9d9a806fcd884a4ddee8086bfe92594611da9f/src/trophy/user/getUserTrophiesEarnedForTitle.ts)和[具体字段](https://github.com/achievements-app/psn-api/blob/1e9d9a806fcd884a4ddee8086bfe92594611da9f/src/models/trophy.model.ts)。|优先读本人已有的 Playnite 导出，或能确认账号和奖杯集的 JSON。社区库的[授权说明](https://github.com/achievements-app/psn-api/blob/1e9d9a806fcd884a4ddee8086bfe92594611da9f/README.md#L45-L61)把 NPSSO 视为等同密码的秘密。[Sony 美区条款 §10.7](https://www.playstation.com/en-us/legal/terms-of-service/)限制自动化操作。未获适用授权前不从浏览器提取会话，不承诺在线全库直连。|
|Switch / Switch 2|nxapi 的[游玩记录命令](https://github.com/samuelthomas2774/nxapi/blob/47c9d35d9d51d33e62dd6d3733b616e0ad31b02b/src/cli/nso/play-activity.ts)支持 JSON。[家长控制日报](https://github.com/samuelthomas2774/nxapi/blob/47c9d35d9d51d33e62dd6d3733b616e0ad31b02b/src/api/moon-types.ts#L125-L201)可区分设备、玩家和应用。|适合导入游玩记录。未发现统一奖杯表。[Nintendo Switch App](https://www.nintendo.com/jp/nintendo-switch-app/index.html)支持特定作品联动，[ZELDA NOTES 的称号](https://www.nintendo.com/jp/zelda/notes/botw_totk/index.html)只属于对应作品。两代硬件的数据覆盖均需本人样本验证。|
|Xbox|[OpenXbox](https://github.com/OpenXbox/xbox-webapi-python/blob/672f34f256f18640d387147867950234fc2e140f/xbox/webapi/api/provider/achievements/__init__.py)区分 360 与新版格式。[官方 REST v2](https://docs.xbox.com/reference/live/rest/uri/achievements/uri-achievementsusersxuidachievementsgetv2)支持按多个 Title ID 查询当前用户和分页。|文件可解析。注册 Microsoft 个人账号应用成功仍要验证 Xbox 授权范围、XSTS 以及跨发行商读取能力。[社区示例](https://github.com/OpenXbox/xbox-webapi-python/blob/672f34f256f18640d387147867950234fc2e140f/README.md#L10-L18)和[官方 Web 示例](https://docs.xbox.com/services/xbox-services/fundamentals/s2s-auth-calls/service-authentication/live-website-authentication)均涉及机密，不能照搬进公开发行的客户端。|
|Epic|[Legendary 的 JSON 命令](https://github.com/legendary-gl/legendary/blob/0.21.1/legendary/cli.py#L2671-L2689)和[字段组装](https://github.com/legendary-gl/legendary/blob/0.21.1/legendary/core.py#L359-L430)覆盖 XP、进度和解锁时间。[Playnite 实现](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Providers/Epic/EpicApiClient.cs#L314-L337)有独立的玩家查询。|接受已有 JSON 或 CSV。先确认产品和玩家，未知进度保持未知。当前游戏库导入用的安装清单没有个人成就。[EOS 品牌审核](https://dev.epicgames.com/docs/epic-online-services/accounts-and-social/eos-epic-account-services/brand-review/brand-review-intro)不授予跨产品访问权。|
|GOG|Playnite 的 [Galaxy 本地读取器](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Providers/GOG/Local/GogGalaxyDbReader.cs#L12-L119)按发行版和用户读 SQLite。|Windows 优先验证用户选定的本地 Galaxy 数据库。只能据此确认已有解锁，不能推断锁定项或完整分母。其他端可以读导出文件。|
|Steam|[Playnite 的目录定位](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Providers/Steam/Local/SteamInstallLocator.cs#L33-L60)和[统计读取](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Providers/Steam/Local/SteamLocalStatsReader.cs#L74-L158)表明可以从电脑上的两份本地文件组合部分解锁和进度条。|保留现有 [Web API](https://partner.steamgames.com/doc/webapi/ISteamUserStats) 全库流程。可新增无 Key 的桌面本地补录。缓存未生成或不完整时不能保证覆盖，扫码登录本身也不提供 Web API Key。|
|RetroAchievements|[个人 API Key](https://api-docs.retroachievements.org/getting-started)、[分页进度](https://api-docs.retroachievements.org/v1/get-user-completion-progress)和[逐游戏详情](https://api-docs.retroachievements.org/v1/get-game-info-and-user-progress)有公开文档。|可用现有 Ktor 直连。保留普通与 Hardcore 两种解锁时间，合并查看按成就 ID 去重。只反映该服务的记录，不代表任天堂主机官方奖杯。|

### PSN 和 Nintendo 的关键区别

- PSN 授权数据中的 `npServiceName + npCommunicationId + trophyId` 标识奖杯，另加玩家账号标识进度。PS3、PS4、Vita 使用 trophy，PS5 使用 trophy2。标题相同的 PS4 与 PS5 版可能拥有两套奖杯。同一作品可共享详情页，各集合独立计数。保留 DLC 组、杯色、隐藏标记、获得时间。按 ID 连接定义和进度，不按顺序。核对版本及分页总数，局部缺失保持待确认。
- Nintendo 的[游戏记录字段](https://github.com/samuelthomas2774/nxapi/blob/47c9d35d9d51d33e62dd6d3733b616e0ad31b02b/src/api/coral-types.ts#L278-L285)中首次游玩值 0 表示没有有效时间。社区[显示函数](https://github.com/samuelthomas2774/nxapi/blob/47c9d35d9d51d33e62dd6d3733b616e0ad31b02b/src/util/misc.ts#L9-L18)按分钟解释累计时长。只有累计值时不拆成日或小时。日报保留设备、玩家、应用 ID、原始日期和时区偏移。排除匿名玩家，跳过尚在计算的日报，按同一天同一来源替换快照。不得将设备总时长、个人分项和累计时长相加。日报的 ACHIEVED 是日报结果，不用于创建游戏奖杯。
- [nxapi 说明](https://github.com/samuelthomas2774/nxapi/blob/47c9d35d9d51d33e62dd6d3733b616e0ad31b02b/README.md#L11-L35)显示 NSO 自动登录默认依赖额外服务。查到的 play-activity 命令来自固定源码版本，在 [v1.6.1](https://github.com/samuelthomas2774/nxapi/releases/tag/v1.6.1) 未找到同路径。不能保证旧版可直接导出，也不将中转服务加入 Momently。

## 2. 一次导入多个平台的方案

已核对 [PlayniteAchievements v4.3.4](https://github.com/justin-delano/PlayniteAchievements/releases/tag/v4.3.4) 的[维护设置按钮](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Views/Settings/General/MaintenanceSettingsSection.xaml#L187-L191)、[点击处理](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Views/Settings/General/MaintenanceSettingsSection.xaml.cs#L704-L720)和[六份 CSV 的导出实现](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Services/Database/CacheCsvExporter.cs#L23-L200)。这项能力属于插件。Momently 只接收已有文件，不要求安装插件或连接用户账号。

建议从「游戏 → 从平台导入 → 成就文件」选择同批次的五份明细表，显示来源、本人账号、匹配作品、无法确认的版本与新增解锁数。默认排除好友。身份可靠的条目一次确认，缺失平台 ID 的单独核对，可全部跳过。导入完成可离线查看，每次重导重新预览。撤销只撤本批新写入且之后未修改的记录。

|文件|关联与校验|
|---|---|
|Users.csv|按 ProviderKey、ExternalUserId 和 IsCurrentUser 选本人。缺失身份先核对，不能按显示名认人。|
|Games.csv|按 Id 连接文件内部记录，保留 ProviderPlatformKey、ProviderGameId 和 PlayniteGameId。|
|UserGameProgress.csv|用 UserId、GameId 确认账号与游戏的组合，保留汇总值用来核对完整性。|
|AchievementDefinitions.csv|按 GameId 归属，用 ApiName 区分成就，保留名称、说明、杯色、隐藏和上限。忽略导出的任意本机图标路径。|
|UserAchievements.csv|通过 UserGameProgressId 和 AchievementDefinitionId 双向核对同一游戏，读取 Unlocked、UnlockTimeUtc、ProgressNum 和 ProgressDenom。|

第六份 AchievementSummary.csv 只有用户名，没有稳定账号 ID。仅用于核对。尤其注意[上游 GameRow](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Services/Database/Rows/GameRow.cs) 的字符串 ProviderGameKey 未列入 Games.csv。不能直接假设 PlayniteGameId 就是 PSN 奖杯集 ID。没有稳定平台标识的记录只能保留导出来源与手动绑定，不能与将来的直连结果自动合并。

## 3. 不增加依赖的实现边界

- **共享层**沿用 Ktor、kotlinx.serialization、SQLDelight。CSV 用 Kotlin 状态机按行解析并限制文件、字段、行数和总内存，支持 BOM、双引号、换行和逗号。JSON 分来源解析。现有 GameStore 只有 STEAM 与 EPIC，GameAchievementSet 校验 SteamID64 和 AppID。新来源单独定义成就集身份，避免伪造 Steam ID 或放宽既有校验。读取端保留来源、账号、平台版本、集合、内部成就代码和可选时间。写入前再次校验归属，失败不覆盖旧记录。
- **本地补录**。Steam 只读用户指定目录下 appcache/stats 中同属一个 AppID 的 UserGameStatsSchema 与 UserGameStats 文件。校验账号、大小、嵌套层数、定义和位映射。GOG 单独打开只读 SQLite 连接，限定 UserAchievements 表与字段。其 apikey 列是成就代码。不得复制整份客户端数据库、读取登录资料、关闭 WAL 或修改原库。遇到占用或结构变化提示稍后重试。两项均需真实文件验证。
- **系统登录**。按 [RFC 8252 §8.12](https://www.rfc-editor.org/rfc/rfc8252#section-8.12)，第三方 OAuth 使用外部用户代理。Android 使用系统浏览器 Intent，iOS 用 [ASWebAuthenticationSession](https://developer.apple.com/documentation/authenticationservices/aswebauthenticationsession)，桌面用默认浏览器。支持原生公共客户端的服务才启用授权码与 [PKCE](https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-auth-code-flow)，核对 state 和预注册回调。普通 WebView 可展示允许嵌入的说明页，不读取 Cookie、截取密码或注入登录脚本。切换浏览器组件不会扩大 API 权限。
- **确认和安全**。写入由用户确认。时间未知仍保留解锁，未解锁即使带日期也不生成事件。撤销标记、进度回退、账号或版本冲突均单列核对。图标下载另行核实许可。个人密钥使用已有安全存储，日志、导出与备份排除凭据和鉴权 URL。

## 4. 本轮验证与下一步

独立 Kotlin/JVM 实验复用现有 JSON 库，无网络请求、无应用数据库写入。共 17 项检查通过。

- Playnite 五表最小合成样本通过 8 项检查，覆盖同名异版、好友排除、时间偏移、重复 ID、跨游戏错配、引号和截断输入。
- PSN 和 Nintendo 合成样本通过 5 项检查，覆盖乱序匹配、隐藏项、版本冲突、缺页和首次游玩时间为零。
- [OpenXbox 公开响应样本](https://github.com/OpenXbox/xbox-webapi-python/tree/672f34f256f18640d387147867950234fc2e140f/tests/data/responses)中 achievements_360_all、achievements_360_earned、achievements_one_details 共 17 行，4 项检查通过。未解锁条目里可以出现 2002 年或公元 1 年的占位日期，必须先看 unlocked 或 progressState。

上述验证仅覆盖文件字段，不代表已获得平台授权、完成真实账号登录或跑过五端。建议先做五表预览和 PSN 版本核对，再做 Switch 游玩记录、Epic JSON、Steam 与 GOG 本地只读补录。在线接入优先 RetroAchievements。PSN、Xbox 等先用 Momently 自己的授权验证两款不同发行商游戏，再决定是否开放直连。
