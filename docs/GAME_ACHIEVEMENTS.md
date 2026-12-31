# 游戏成就与奖杯导入

核对日期为 2026-12-31。这里的“跨库”指用户授权 Momently 从同一平台的多款第三方游戏中读取自己的成就，确认后保存在本机。目标覆盖 Windows、macOS、Linux、Android 和 iOS，无自建服务端，不替玩家解锁或修改平台进度。

**[本版多平台检查入口和支持范围](GAME_PLATFORM_RESEARCH.md)**。桌面已支持扫描本机 Steam、Galaxy、已缓存的跨平台记录和部分模拟器档案。Epic 在线查询需要本人授权。PSN 和 Nintendo 云端登录未接入。

下文将官方文档、社区代码和工程建议分开。核对仅访问公开资料与项目源码，未使用玩家账号、密钥、私有数据或合作方权限。能看到接口说明、能在官方应用中查看成就、第三方客户端获准批量保存数据，分别需要独立证据。

## Steam 本地成就和图片

桌面端进入「游戏 → 从平台导入 → 平台成就与游玩记录 → Steam → 检查本机」。便携安装可选 Steam 目录。确认批次后，成就页使用已解锁彩色图和未解锁灰色图。隐藏且未解锁的条目不会加载或显示图片。已有资料库打开时自动补缺，打开某款游戏的成就页也会单独尝试，不用重新导入。

1. 用已确认的 AppID、成就内部代码和解锁状态定位图片。已有图片直接读取 SQLite。桌面端从 `appcache/stats/UserGameStatsSchema_<AppID>.bin` 的 `display.icon` 和 `display.icon_gray` 读取文件名。检查统计目录、按 AppID 划分的目录及对应的 librarycache 常见目录。Steam 客户端并不保证缓存独立的原图文件。
2. 启用游戏的 Steam 资料源时，缺少定义的条目可按 AppID 查询 [Steam 公开游戏成就定义示例](https://api.steampowered.com/IPlayerService/GetGameAchievements/v1/?appid=620&language=english)，按 `internal_name` 精确匹配，缺图时从 Steam CDN 获取。无需 Web API Key，不发送 SteamID 或玩家令牌。仅本机模式不联网。未公开、接口变动、限流和离线可能导致部分图标暂时缺失。单图大小限制为 512 KiB，宽高均不超过 1024 像素。
3. 图标与玩家进度独立存放。已缓存的原图没有自动过期或容量淘汰，设置中的手动清理会删除图片并暂停这些图标的整库预取。再次打开成就页可按需恢复。图标缓存不随 JSON 备份导出，不会改动解锁时间、评价和历史记录。
4. 公开定义只补图片，无法提供个人解锁状态。下方的在线进度检查仍需本人密钥。公开接口是按实际响应验证的补充途径，不保证长期可用。

## Steam 在线进度检查

- 在「游戏 → 从平台导入 → Steam」使用「同步 Steam 成就」，也可在导入完成后开始检查。批量入口默认列出当前账号可用的全部已关联游戏，包括以前导入的作品。单款路径为「游戏详情 → 成就」，直接粘贴过 Steam 链接的游戏可填入 17 位 SteamID64。多账号持有时先选择账号。存在相互矛盾的 AppID 时，先在资料来源核对关联。
- 输入本人 Web API Key，已有同账号安全凭据可以留空。一次性密钥不会加入数据库或备份。扫码仅授权原有游戏库操作。勾选后发起只读检查，查看解锁数和新增数，确认保存所选游戏，或跳过。隐私错误可以单独跳过，限流、认证失败会暂停后续请求。重新检查会重新请求数据。
- 首次及切换资料语言时读取定义和玩家进度。日常检查重用本地定义，代码集合变化时补取定义，也可勾选完整刷新。每个账号与 AppID 保存最近确认的资料语言。确认前若批次内任一游戏的归属、标题或已有成就快照改变，整批拒绝。已解锁状态不会退回，缺失时间可以补齐，已有非零时间保留。Steam 移除的定义保留在本地历史中，因此完成率可能与平台有差异。
- SQLite 以本地游戏、账号、AppID、成就内部代码区分记录。更新仅写变化项目与检查时间。支持 JSON 和整库备份中的成就记录恢复。跨设备合并不自动转发玩家快照，在另一台设备可以独立确认相同账号的进度。图标从 Steam CDN 读取，保存在本地，手动清理后可重新下载。图标二进制不写入 JSON。未解锁的隐藏项在界面和读屏中都保密，原始定义可能包含剧透，备份应按个人资料妥善保管。
- 页面内筛选、翻页与离线查看均不向 Steam 回写。成就日期不会生成游玩场次。服务返回的语言和各游戏实际提供的翻译可能不同。

## 各平台可行性

|来源|个人客户端能否跨库读取|官方证据与可行的下一步|
|---|---|---|
|Steam|**有公开路径，逐款查**|[Web API 用户密钥](https://partner.steamgames.com/doc/webapi_overview/auth)和 SteamID64 可用于成就请求。[游戏库](https://partner.steamgames.com/doc/webapi/IPlayerService)取决于可见性。先用已关联的 AppID，逐款核对[定义和个人解锁](https://partner.steamgames.com/doc/webapi/ISteamUserStats)。|
|RetroAchievements|**有公开路径，先分页再逐款查**|[本人 Web API Key](https://api-docs.retroachievements.org/getting-started)配合[用户完成进度](https://api-docs.retroachievements.org/v1/get-user-completion-progress)和[单游戏进度](https://api-docs.retroachievements.org/v1/get-game-info-and-user-progress)。范围是该账号在 RA 的记录，不能据此推断主机商店所有权。|
|Epic Games Store|**未确认官方跨产品授权**|[EOS 客户端策略](https://dev.epicgames.com/docs/epic-online-services/eos-fundamentals/client-and-client-policy/client-policy-reference)允许为产品配置定义与玩家进度读取。[品牌审核说明](https://dev.epicgames.com/docs/epic-online-services/accounts-and-social/eos-epic-account-services/brand-review/brand-review-intro)明确通过审核不授予其他产品的玩家数据访问权。可验证用户自己导出的 Legendary JSON。|
|GOG|**官方 SDK 有单游戏能力，独立跨库授权待核实**|[GALAXY SDK 凭据](https://docs.gog.com/bc-sdk-credentials/)绑定游戏及其 DLC。[统计与成就接口](https://docs.gog.com/galaxyapi/classgalaxy_1_1api_1_1IStats.html)先请求统计与成就，再按内部名称读解锁状态和时间。没有证据表明 Momently 可以用自身身份初始化其他游戏并读取整个账号库。|
|Xbox|**REST 支持多游戏，客户端资格待核实**|[Achievements v2](https://docs.xbox.com/reference/live/rest/uri/achievements/uri-achievementsusersxuidachievementsgetv2)要求 XUID 匹配当前授权用户，允许多个 Title ID，支持分页、仅已解锁和语言回退。需先验证 Momently 自己的应用注册与授权范围。|
|PlayStation Network|**官方可查看及同步，未确认开放第三方全库 API**|[Sony 官方说明](https://www.playstation.com/en-us/support/games/how-to-earn-trophies-on-playstation--consoles/)支持在 PS4、PS5 查看和手动同步奖杯。[美区条款 §10.7](https://www.playstation.com/en-us/legal/terms-of-service/)限制脚本、机器人等自动化交互。按用户所在地区核对条款，不提供抓取账号页面或复用浏览器会话的接入。|
|Nintendo Switch / Switch 2|**未查到统一的跨游戏成就读取接口**|[Nintendo Switch App](https://www.nintendo.com/jp/nintendo-switch-app/index.html)介绍了两代主机的支持范围和指定游戏联动。[ZELDA NOTES](https://www.nintendo.com/jp/zelda/notes/botw_totk/index.html)能依作品游玩记录授予称号。[开发者门户](https://developer.nintendo.com/faq)接受个人开发者注册，公开说明没有承诺读取其他游戏的玩家记录。逐作品核实可导出资料，保留作品和版本归属。|
|Google Play Games / Apple Game Center|**公开接口面向接入的游戏**|Google 的[定义](https://developer.android.com/games/services/web/api/rest/v1/achievementDefinitions/list)和[个人进度](https://developer.android.com/games/services/web/api/rest/v1/achievements/list)均限定当前应用。Apple 的 [GKAchievement](https://developer.apple.com/documentation/gamekit/gkachievement)读取已为游戏配置并上报的进度。[GameKit 仪表盘](https://developer.apple.com/documentation/gamekit/gkachievementdescription)能让玩家浏览其他数据，未见第三方应用批量读取其他厂商成就的授权。|

## 接入细节和证据边界

### Steam

1. 采用 [Valve 公共 Web API 主机](https://partner.steamgames.com/doc/webapi_overview)和用户自己的密钥。Steam 登录、扫码或粘贴商店链接可以帮助找到账号或游戏。成就请求单独校验 Web API 用户密钥，不推定已有登录会话带有相同权限。
2. 按 AppID 请求 `GetSchemaForGame/v2`，按 SteamID64 和 AppID 请求 `GetPlayerAchievements/v1`。用定义的 `name` 对应玩家记录的 `apiname`，保留语言、隐藏标记、解锁状态和可选时间。不用翻译后的标题匹配。全球百分比仅用于展示稀有度，不能据此推算个人解锁或计数进度。
3. [Valve 的解锁时间文档](https://partner.steamgames.com/doc/api/ISteamUserStats#GetAchievementAndUnlockTime)说明 2009 年 12 月开始跟踪时间之前的解锁可能为零。对已解锁且时间缺失或为零的记录保留“已获得，时间未知”，不放入 1970 年或本次导入当天。
4. [Steam Web API 条款](https://steamcommunity.com/dev/apiterms)要求按用户请求取数、告知保存内容、公开隐私政策、保护密钥，并规定每天最多 100,000 次调用。手动选中游戏后才发起检查，按需刷新定义，限制并发，限流后暂停，等待用户重试。上线前复核条款、数据存储地点与图片许可。

当前工作区可核对 [Steam 读取逻辑](../data/src/commonMain/kotlin/app/momently/data/providers/SteamAchievements.kt)、[预览与确认](../data/src/commonMain/kotlin/app/momently/data/AchievementStore.kt)和[数据库表](../data/src/commonMain/sqldelight/app/momently/db/SteamAchievements.sq)。这些是 Steam Web API 专属路径。桌面客户端记录使用独立的来源和账号标识。

### RetroAchievements

先用用户名定位账号，持久关联采用稳定的 ULID。分页取游戏范围后，按游戏 ID 获取成就与用户进度。分别保留 `DateEarned` 与 `DateEarnedHardcore`，一个成就在不同模式下的进度分开展示，合并查看时避免重复计数。响应示例中的日期字符串没有显式偏移，确认来源时区后再做小时统计。官方快捷入门将 Kotlin 库列为 JVM 客户端，跨五端可优先验证直接 HTTP 请求。查询参数中的密钥必须从网络日志和错误报告中移除。

### Epic 和 GOG 的社区证据

- [Legendary 0.21.1 导出命令](https://github.com/legendary-gl/legendary/blob/0.21.1/legendary/cli.py#L2671-L2689)支持本人登录后执行 `legendary achievements <AppName> --json`。其[结果组装](https://github.com/legendary-gl/legendary/blob/0.21.1/legendary/core.py#L345-L430)包含已完成、进行中、未开始、隐藏项、XP、解锁日期和本地化文案。读取用户选定的结果文件即可，无需获取 Legendary 的凭据。文件不一定带账号和游戏标识，导入前要指定账号与游戏，核对 namespace、成就集合和名称。工具遇到缺失玩家记录会生成默认零值，不能用该结果清空原有进度。
- [Heroic 的 GOG 实现](https://github.com/Heroic-Games-Launcher/HeroicGamesLauncher/blob/f6bc4108b984afd87f5de59153f24f93acf21324/src/backend/storeManagers/gog/games.ts#L182-L210)会按登录用户、游戏标识和语言查询。它在缺少凭据或请求失败时也可能返回空列表。该代码能说明社区已有读取实践，不能证明 GOG 授权 Momently 复制其登录流程，或 Heroic 提供标准成就导出。先取得官方授权说明或用户依法取得的样本文件。

### Xbox、PSN 和 Nintendo

- Xbox [成就返回体](https://docs.xbox.com/reference/live/rest/json/json-achievementv2)包含服务配置 ID、成就 ID、进度、秘密标志及解锁时间示例。需要把接口容量和授权分开验证。[游戏接入指南](https://docs.xbox.com/services/xbox-services/player-data/achievements/title-managed/how-to/live-how-to-get-achievements)要求完整 Xbox 服务资格和产品配置。[网站登录示例](https://docs.xbox.com/services/xbox-services/fundamentals/s2s-auth-calls/service-authentication/live-website-authentication)涉及应用注册、用户同意、客户端机密和 XSTS。Momently 不在客户端嵌入共享机密。若能获得适合原生公共客户端的许可和登录方式，用授权测试账号对两款不同发行商游戏验证，多页完整返回后再评估全库覆盖率。
- PSN 可先在官方设备上补同步，再核对奖杯。Sony [隐私政策](https://www.playstation.com/en-us/legal/privacy-policy/)列出了奖杯等数据及分地区的数据访问权。申请本人资料副本后，先检查实际文件是否包含逐项奖杯、游戏版本与解锁时间，再决定是否能导入。没有样本前不宣称下载包覆盖完整奖杯。
- Switch 与 Switch 2 的单作称号按各自来源保存。只有游玩时间、活动记录、任务奖励或截图时，可作为个人记录或附件，不据此生成平台级解锁。用户若有权提供结构化导出，再按具体作品做解析和复核。

## 后续平台接入与验证建议

1. **先关联再确认。** 从已关联的游戏和账号发起检查，列出新增、时间补全、冲突、无权限和不支持。可一次确认所选、跳过或重新指定账号。确认前重新检查关联及本地版本。重试重新预览。后台检查不得直接变更个人记录。
2. **分平台计数。** 成就身份包含来源、游戏或成就集合、内部 ID。个人进度再加账号和必要的模式。跨商店同一作品共用详情页，分开列出完成率。分母不完整时只显示已确认解锁数量。隐藏项默认遮挡剧透。
3. **保护已有记录。** 私密账号、授权失效、空响应、缺页、定义变更和网络错误不清空旧值。已解锁回退、同一项出现两个不同的有效时间，留待人工复核。有明确时区的解锁时刻按 UTC 保存，按用户统计时区展示。解锁时间不能还原[游玩会话](GAME_PLAYTIME.md)。
4. **限制持久化范围。** 只保存获得授权的记录和必要来源信息。凭据使用系统安全存储，日志、备份、同步均排除令牌、密钥和鉴权 URL。图标可读取不代表允许永久缓存或再分发。整库备份恢复和多设备合并分别验收，不能从备份功能推断已支持实时同步。
5. **真实账号验收。** 优先对照官方页面核对有成就、无成就、私密资料、隐藏项、DLC、缺失时间和跨语言场景。用同一游戏两个账号和同一账号两台设备检查隔离、重复导入零新增、离线重启可读、关联变化时拒绝旧预览。未通过的平台保持待验证状态。
