# 多平台成就与游玩记录的社区实现核查

核对日期为 2026-12-31。范围为纯客户端、五端共用数据定义、不新增依赖。下文按源码可见的能力、运行验证、仍需授权的部分区分。

## 本版可以直接使用的功能

桌面端进入「游戏 → 从平台导入 → 平台成就与游玩记录」，选择平台后点「检查本机」。也可以从游戏详情的「成就」或「平台记录」打开。入口检查整个所选平台，不会把扫描到的全部作品关联到当前游戏。首次检查只读取已安装客户端的常见目录。便携版或自定义路径可以选客户端目录，不需要制作导出文件。不会安装或启动任何第三方工具。

|平台|直接读取的内容|范围和限制|
|---|---|---|
|Steam|Steam 安装目录的 appcache/stats，配对 UserGameStats 与 UserGameStatsSchema。按账号和 AppID 读取解锁、时间及部分计数进度。|本机检查及[可见图标自动补全](GAME_ACHIEVEMENTS.md#steam-本地成就和图片)无需密钥。未在本机生成的玩家记录可用已有 Web API 入口。两份来源按同一账号和 AppID 下的成就代码合并展示，分别保留原始快照。|
|PlayStation|已由 Galaxy 或 PlayniteAchievements 同步到本机的 PSN 奖杯。另可读 RPCS3 的本地 TROPUSR.DAT 和明文 TROPCONF.SFM。|未接入 Sony 云端登录。RPCS3 本地档案独立显示，不能证明此账号已在 PSN 解锁。|
|Nintendo Switch|已有的 nxapi 家长控制日报和 Ryujinx 本机游戏元数据。|未接入 Nintendo 云端登录。前者按设备、玩家、应用和日期处理，后者只提供累计时长。不据此生成游戏成就。|
|GOG|安装的 Galaxy 客户端数据库 galaxy-2.0.db，存在时补读各游戏的 gameplay.db。也可读取已安装的 PlayniteAchievements。|SQLite 只读连接。仅有解锁记录时标记清单不完整，不以已知条目推算完成率。|
|Epic|使用 Momently 保存的 Epic 会话检查本人在线游戏库及成就，也能扫描已有 Legendary、Heroic、Galaxy 或 PlayniteAchievements 记录。|在线方式需原有的 Epic 授权客户端配置和相应服务权限。只装有 Epic 游戏清单时无法从清单推算解锁。社区使用的商店查询未获公开跨产品可用性保证。|

**Epic 在线检查**。在已配置个人授权客户端的桌面版中，先通过原有 Epic 游戏库登录并保存授权，再选择「平台成就与游玩记录 → Epic Games → 检查 Epic 在线成就」。查询只发往 Epic，按账号和 sandbox 校验返回结果。登录过期需重新授权。无权限、限流或缺少玩家记录时保留原数据。不会从其他程序提取登录凭据。

**核对与移除**。先选来源和账号，再逐项勾选或批量选择，最后确认保存。已确认的绑定会复用。仅名称相同的条目必须自己决定关联到哪个版本，没有指定目标时会新建游戏。部分来源只有本机用户编号，需先核实账号。每次检查只更新选中的项目，不会覆盖个人评分和评价，不会向平台写入。详情中可按状态筛选和分页，未解锁的隐藏成就不展示剧透。确认移除只会删除本地来源快照，不删除游戏或手动记录。扫描路径不进入个人数据备份。

**时长**。Switch 的设备日报按天保存，更新相同日期会替换该日值，累计时长不拆成单次游玩。有日报时保留同日的手动备注，图表只算一次。游戏详情可以查看每日时长。没有日期的累计时长不进入按日图表。不同来源是独立观测，同一游戏不能同时叠加两个 Switch 来源的计时。

**设备范围**。本机扫描只在桌面版开放。手机系统不允许直接扫描其他应用的私有数据目录。保存的数据可通过 Momently 备份恢复到其他端离线查看。账号快照不经后台自动转发到另一台设备。

本版的 Kotlin/JVM 和 Compose 测试使用构造的本地客户端文件、临时 SQLite、模拟网络响应，未访问私人账号或主机。没有使用真实 Epic 账号或各客户端的真实玩家库完成验收。下文记录调研时的社区能力和未来可行路径，不能据此推断支持额外的在线服务或 CSV 导入。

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

## 2. 备选文件方案（未接入 CSV）

已核对 [PlayniteAchievements v4.3.4](https://github.com/justin-delano/PlayniteAchievements/releases/tag/v4.3.4) 的[维护设置按钮](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Views/Settings/General/MaintenanceSettingsSection.xaml#L187-L191)、[点击处理](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Views/Settings/General/MaintenanceSettingsSection.xaml.cs#L704-L720)和[六份 CSV 的导出实现](https://github.com/justin-delano/PlayniteAchievements/blob/v4.3.4/source/Services/Database/CacheCsvExporter.cs#L23-L200)。这项能力属于插件。本版直接读取已有插件的数据库。下述导出方案仅用于分析上游表关系。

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

## 4. 前期独立解析实验

独立 Kotlin/JVM 实验复用现有 JSON 库，无网络请求、无应用数据库写入。共 17 项检查通过。

- Playnite 五表最小合成样本通过 8 项检查，覆盖同名异版、好友排除、时间偏移、重复 ID、跨游戏错配、引号和截断输入。
- PSN 和 Nintendo 合成样本通过 5 项检查，覆盖乱序匹配、隐藏项、版本冲突、缺页和首次游玩时间为零。
- [OpenXbox 公开响应样本](https://github.com/OpenXbox/xbox-webapi-python/tree/672f34f256f18640d387147867950234fc2e140f/tests/data/responses)中 achievements_360_all、achievements_360_earned、achievements_one_details 共 17 行，4 项检查通过。未解锁条目里可以出现 2002 年或公元 1 年的占位日期，必须先看 unlocked 或 progressState。

上述验证仅覆盖文件字段，不代表已获得平台授权、完成真实账号登录或跑过五端。

## Steam 海报语言核对

对 `IStoreBrowseService/GetItems/v1/` 的公开查询传入 AppID、`context.language`、`context.country_code` 和 `data_request.include_assets`，读取匹配 AppID 的 `assets.library_capsule`。在中国区和美国区分别请求 `schinese` 和 `english`，AppID 2358720 的中文结果均为 `library_600x900_schinese.jpg`，英文结果均为 `library_600x900.jpg`。同批的 620、413150、1245620、1086940、1145360 在这四组请求中均只给出通用竖图。样本说明语言可以改变封面，不能据此推断所有地区的所有作品都有相同可用性。

仅接受对应 AppID 在指定 Steam CDN 上的标准竖图和简体中文竖图文件名。核对结果在进程中最多复用 12 小时，已下载的两个版本独立保存在本机。版本切换在事务中复核原封面和关联关系。手动清理会同时清除两个版本。该公开接口的可用性和字段可能变化，缺少有效结果时不猜测其他图片网址。
