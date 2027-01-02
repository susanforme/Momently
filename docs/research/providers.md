# 02 · Provider、授权与同步可行性

[回到规划](../PLAN.md) · 2026-12-29 UTC。链接为本轮核查入口。下文区分文档能力与项目建议。没有使用真实账号、抓取用户媒体库或测量命中率。没有写明的价格、缓存权、热链权、再分发权和配额均未确认。上线前以申请时合同、地区、账户等级及实际服务版本重新核对。

## 本轮新增的可用路径

- 游戏添加优先进入[平台导入与批量核对](platform-library.md)。Steam 可扫码或使用个人密钥查询可见库，Epic 桌面在客户端获准读取账号游戏库后可通过系统浏览器授权读取累计时长，桌面也可读取用户指定的 Heroic 本机游戏资料和累计分钟数。各端可导入清单和授权导出文件。两类安装清单都无法证明完整权益与总时长。
- [游戏资料与图库](game-catalog.md)记录各服务的凭据、查询范围、署名和预览限制。Steam 和 IGDB 关联可用作资料反查依据。
- [TMDB 资料扩展](tmdb-scenes.md)记录别名、外部 ID、剧集目录和图片候选。重新读取外部快照不修改个人记录。
- [音乐、历史和 Emby 进度核验](server-b.md)记录两种媒体服务器的操作与限制。下方旧版验证表保留各次测试的历史范围，当前 Emby 进度能力以隔离实例的版本核验为准。

## 已接入的检索与封面

四类媒体均可由用户主动搜索、核对并关联来源。只保存选中的候选快照，个人标题、评分和历史保持独立。下表是 2026-12-29 UTC 的公开样例 `curl` 探测，仅验证当次 HTTP 响应及字段，未测试五端应用、长期可用性或匹配准确率。其余章节包括后续候选和设计建议。

|适配器与官方依据|使用边界|本次探测|
|---|---|---|
|[Wikidata 条目检索](https://www.wikidata.org/w/api.php?action=help&modules=wbsearchentities) · [许可](https://www.wikidata.org/wiki/Wikidata:Licensing) · [限流](https://www.mediawiki.org/wiki/Wikimedia_APIs/Rate_limits)|条目 ID、标签、描述等结构化数据按 CC0 使用，外链图片须另核。中英文分别设置检索语言 `language` 和显示语言 `uselang`，可能回退。检索不限媒体类型，同名小说、剧集、游戏需人工区分。合规 User-Agent 的未登录机器人档为 200 次/分钟。|中文「三体」返回 200，共 12 条，首项 [Q110652727](https://www.wikidata.org/wiki/Q110652727)。|
|[TVmaze API、缓存与授权](https://www.tvmaze.com/api) · [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)|仅剧集。以原条目链接署名，分享改编数据须注明修改并按相同许可共享。官方允许图片热链，建议客户端缓存，固定 URL 可无限期缓存，换图会换 URL。单图公开再分发权另核。每 IP 每 10 秒至少允许 20 次 API 请求。|[Dark](https://api.tvmaze.com/search/shows?q=Dark) 返回 200，共 10 条，含剧集 [17861](https://www.tvmaze.com/shows/17861) 及 HTTPS 海报地址。|
|[MusicBrainz 录音检索](https://musicbrainz.org/doc/MusicBrainz_API/Search) · [数据许可](https://musicbrainz.org/doc/About/Data_License) · [限流](https://musicbrainz.org/doc/MusicBrainz_API/Rate_Limiting)|按录音 MBID 关联标题、艺人署名等元数据，不获取音频。核心数据为 CC0，补充数据适用 CC BY-NC-SA 3.0，商业接入另核。提供可识别的应用及联系地址，每 IP 平均最多 1 次/秒。|两次请求遇到 503。稍后按录音标题 “We Will Rock You” 检索返回 200，共 12 条，[首项](https://musicbrainz.org/recording/738ce955-61a0-4202-bef5-e0d23dc2f9e6) 含艺人署名。|
|[FreeToGame 公开 API](https://www.freetogame.com/api-doc) · [站点条款](https://www.freetogame.com/terms-of-use)|免费 PC、浏览器游戏，开发商、发行商、平台与横版缩略图。个人和商业使用 API 数据均需有效来源链接，官方建议不超过 10 请求/秒。免密钥获取目录，英语标题在本机匹配，不发送个人游戏名。游戏美术版权与数据许可分开。|[游戏目录](https://www.freetogame.com/api/games) 返回 200、420 条，ID 540 的[缩略图](https://www.freetogame.com/g/540/thumbnail.jpg) HEAD 返回 200 JPEG。后续 GET 样例中 Age 超过 max-age，客户端拒绝保存该过期响应。|
|[MusicBrainz 发行](https://musicbrainz.org/doc/MusicBrainz_API#Browse) · [Cover Art Archive 接口](https://musicbrainz.org/doc/Cover_Art_Archive/API) · [版权提示](https://musicbrainz.org/doc/Cover_Art_Archive)|先选录音，再查首批 25 个发行，仅列有公开正封面的发行。用户核对版本并选择预览 500 px 正面图，向 CAA 发送发行 ID，不发送音乐库。仅允许跟随委托给 Internet Archive、发行 ID 完全相同的 HTTPS 图片地址。无普遍图片授权。|[录音查发行](https://musicbrainz.org/ws/2/release?recording=738ce955-61a0-4202-bef5-e0d23dc2f9e6&limit=12&fmt=json) 返回 200、1 个发行、无正面图。另一个[独立封面样例](https://coverartarchive.org/release/76df3287-6cda-33eb-8e9a-044b5e15ffdd/front-500) 的 HEAD 经 307、302 后返回 200 JPEG。未获取音频。|
|[TMDB 应用认证](https://developer.themoviedb.org/docs/authentication-application) · [电影](https://developer.themoviedb.org/reference/search-movie) · [剧集](https://developer.themoviedb.org/reference/search-tv) · [标识](https://www.themoviedb.org/about/logos-attribution)|个人非商业使用，用户在设置中验证自己的应用读取令牌，凭据存入系统密钥库。仅固定 API 域名接收 Bearer 请求头，不跟随跳转。电影和剧集按路径隔离，详情附带演职员。海报只允许 image.tmdb.org 的 w342 JPEG/PNG 路径，图片请求不含令牌。|使用 MockEngine 检查请求、拒绝访问、跳转、无效编号和评分。Linux 隔离密钥库验证凭据读写。未使用真实 TMDB 凭据验证线上内容。|

**新建电影**　可直接手填，或先联网预览，再选择 Wikidata 片名并调整个人标题。点击保存时将片名、个人记录与选定的来源一并写入同一 SQLite 事务。取消不会写入。Wikidata 检索不区分作品类型，不从描述推断年份。TMDB 确认后保存独立快照。启动时清理超过 150 天的快照及关联编号，断开连接清理全部 TMDB 关联。海报上限 7 天，快照与图片均不进入长期备份。

**客户端策略**　同一进程按来源串行检索，Wikidata、TVmaze、MusicBrainz（含查发行）、FreeToGame、TMDB 最短请求间隔分别为 400、550、1100、300、150 毫秒，最多显示 12 条。共享 IP 仍可能触发限流。仅用 HTTPS，元数据与图片响应分别限制为 2 MiB 和 5 MiB。429 或 503 提示服务繁忙，稍后手动重试。超时或无效响应按失败处理，保留本地数据。FreeToGame 和 CAA 图片需另行确认有权离线保存，缩略图与原图不因可访问而自动获得再分发许可。

## 游戏的关键选择

**建议按用途组合。** 用户可完全手工创建。先评估 IGDB 的作品和版本检索，Steam 只补拥有关系与时长，SteamGridDB 只补选图。老游戏和跨区发行查 MobyGames 或 TheGamesDB。现有 FreeToGame 只覆盖免费游戏，可用 Wikidata 补充条目信息，其他来源按样本缺口决定。Momently 永久采用纯客户端架构。IGDB 保留为数据覆盖候选，不内置 Twitch Client Secret。只有在官方允许个人应用凭据由用户自行配置或提供适用于公开客户端的授权方式时才接入。没有合规直连路径就暂缓，绝不为此建设代理。Apple Music 等需私钥签名的接口同样受此限制。

|来源与官方证据|内容、ID 与图片|接入、限制和建议|
|---|---|---|
|[IGDB v4](https://api-docs.igdb.com/)|Game、平台、发行日期、involved_companies 的开发/发行角色、version_parent、DLC、重制关系、external_games、别名与地区本地化。cover、artwork、截图，可按比例选背景。不能保证每款都有横竖双封或透明 Logo。|Twitch 应用 Client ID 和客户端凭据换令牌，4 请求/秒且最多 8 个在途请求。FAQ 允许本地缓存数据，称 API 免费，变现项目要走合作和可见署名。Twitch 法律页本次仅返回外壳，图片再分发及合同细节未核清。|
|[Steam Web API](https://partner.steamgames.com/doc/webapi/IPlayerService)、[条款](https://steamcommunity.com/dev/apiterms)、[库美术规格](https://partner.steamgames.com/doc/store/assets/libraryassets)|SteamID 下 GetOwnedGames 等受可见性影响。AppID 识别应用，不能代表所有版本。商店有本地化和库封面、Hero、Logo 等素材规格，不能据此推断第三方读取权。|Web API Key 保密，条款上限 100,000 次/日，不套给 Store。未确认公开稳定的 Store appdetails 合约，不依赖推测 CDN 路径、商店抓取或受发行商限制的方法。累计时长做来源快照，不重复累加。|
|[SteamGridDB v2 OpenAPI](https://www.steamgriddb.com/static/openapi.yml)|按 gameId 或支持的外部平台 ID 查 Grids（如 600×900、920×430）、Heroes、Logos、Icons，可区分定制素材。不能据此推出开发商、版本或截图。|Bearer API Key。条款页未能读到正文，免费额度、原作者授权、长期缓存、热链与商业使用待确认。作为可选手动选图源，未过许可检查不开启。|
|[RAWG](https://rawg.io/apidocs)|开发商、发行商、平台、商店、标签、DLC、截图，适合补充发现。中文、透明标及跨商店版本精度待测。|需 API Key。定价卡列个人非商业每月 20,000 次、使用页面须反链，Business 每月 149 美元含 50,000 次。依较严格口径处理，商用前核合同。|
|[MobyGames 弃用说明](https://www.mobygames.com/info/api/) 与 [v2](https://documenter.getpostman.com/view/39086103/2sAY55Zci2)|Hobbyist 字段含平台、开发发行、封面和截图。Bronze 增平台发行和宣传图，Silver 增别名、标识、产品码和部分原图。适合评估老游戏、多地区盒装和掌机。|需申请，v1 已弃用。不能把旧页 720 次/小时套给 v2。v2 各级价格和授权待确认，尤其不要把跨源标识当成基础权益。|
|[TheGamesDB 规范](https://api.thegamesdb.net/spec.yaml)|平台、地区、开发发行及游戏 ID，图片分类含 boxart、fanart、banner、clearlogo、screenshot、titlescreen。|补充复古平台样本。规范标示的代码许可不能代替图片许可，配额与商用待核。|
|[Giant Bomb](https://www.giantbomb.com/api/)|官方说明 Games、Releases、Companies 等 API 当前不可用。|暂排除，旧 SDK 不作为可用证据。|
|[PCGamingWiki](https://www.pcgamingwiki.com/wiki/PCGamingWiki:Copyrights)|拟作 PC 技术信息参考，本次版权页返回 403。|暂不自动采集，不推断 API 与图片许可。|

**拟议验证集**：PC 非 Steam、Steam、主机、掌机、独立、老游戏各 10 个，分组去重，另外标记中英别名、移植、重制、合集、DLC 和地区差异。人工标注目标作品与发行。分别记录 Top-1/Top-5、错误自动合并、中文标题与简介覆盖、开发发行完整度、外部 ID、一横一竖封面、背景、透明 Logo、截图及许可可用率。分母为该组全部样本，另报请求失败。未完成前不作覆盖率排名。

**身份案例**：同名原作和重制版是两部作品，用 remake_of 关联。移植优先建同作品下的发行，DLC 有独立条目并关联本体。合集用 contains 多对多。Steam AppID 绑定可确认的具体粒度，不能把一个商店包强绑为唯一作品。先匹配同命名空间、同实体类型的精确键，再核平台、年代和版本。只有标题相同则进候选，用户拒绝的匹配需记住，可撤销合并并保留原关系。

## 电影和剧集

|来源|文档结论与建议|
|---|---|
|[TMDB 电影演职员](https://developer.themoviedb.org/reference/movie-credits)、[剧](https://developer.themoviedb.org/reference/tv-series-details)、[季](https://developer.themoviedb.org/reference/tv-season-details)、[图片](https://developer.themoviedb.org/docs/image-languages)|首选验证电影、剧、季、集、演员和导演。导演从 crew 职务提取，分集演职员独立。按语言请求标题和简介，图片语言另选，海报与背景用[配置和尺寸](https://developer.themoviedb.org/docs/image-basics)组装。中文译名与无字背景命中率待测。|
|[TMDB 条款 §1–3](https://www.themoviedb.org/api-terms-of-use)、[FAQ](https://developer.themoviedb.org/docs/faq)、[限流](https://developer.themoviedb.org/docs/rate-limiting)|非商业依条款免费，商用须协议。按要求在关于或致谢使用官方 Logo 和声明 “This product uses the TMDB API but is not endorsed or certified by TMDB.” 禁止将任何获取的信息缓存超过 6 个月，终止时须清理，限制衍生使用。约 40 次/秒是可变保护值，服从 429。缓存规则覆盖文本、派生搜索索引和图片，不能复制到长期备份绕过。外部 ID 的长期保留也需核实。|
|[TVmaze API](https://www.tvmaze.com/api)|剧集、季、集、特别篇、演员、剧组和图片的补充，别名不能代替完整中文简介。公开接口每 IP 每 10 秒至少 20 次，数据 CC BY-SA，需署名与相同方式共享评估。文档允许图片热链、推荐缓存并说明固定 URL 可长期缓存，单张版权和再发布仍需另核。|
|[IMDb 非商业数据集](https://developer.imdb.com/non-commercial-datasets/)|个人非商业可在条款下持有子集，含 tconst、akas、crew、episode、ratings 等。适合做交叉识别，不提供完整海报库。商业授权与公开 API 价格未核定，不以非官方抓取代替。|

## 音乐

- [MusicBrainz 数据模型](https://musicbrainz.org/doc/MusicBrainz_Database/Schema)、[API](https://musicbrainz.org/doc/MusicBrainz_API) 和 [许可](https://musicbrainz.org/doc/About/Data_License) 支持以 MBID 区分艺人、发行组、具体发行、媒介、音轨和录音。首选非商业元数据，客户端最多每秒 1 次，提供能识别应用和联系人的 User-Agent。核心数据 CC0，补充数据按 CC BY-NC-SA 3.0 等具体分类处理，商用服务另核。
- [Cover Art Archive](https://musicbrainz.org/doc/Cover_Art_Archive/API) 按发行 MBID 查前后封与缩略图，发行组回退要标记为替代封面。图片版权不随 MusicBrainz 核心数据许可转移。缺图或使用权未核清时用占位和用户自有图。
- [Spotify 政策](https://developer.spotify.com/policy)要求相应链接，不允许将元数据、封面或预览作为独立服务或产品。[配额模式](https://developer.spotify.com/documentation/web-api/concepts/quota-modes)涉及账号审批，暂不做独立刮削源。
- [Apple Music API](https://developer.apple.com/documentation/applemusicapi) 提供目录与用户库能力。[开发者令牌](https://developer.apple.com/documentation/applemusicapi/generating-developer-tokens)需要签名，私钥不得随客户端分发。用户授权、地区、缓存和订阅条件另核。[Last.fm 条款](https://www.last.fm/api/tos)本轮返回 406，暂缓收听历史接入。

## Emby 与 Jellyfin 的读写边界

核查 [Emby 认证](https://dev.emby.media/doc/restapi/index.html)、[静态 OpenAPI 4.1.1.0](https://swagger.emby.media/openapi.json) 与 [Jellyfin stable OpenAPI 12.4.0](https://api.jellyfin.org/openapi/jellyfin-openapi-stable.json)。静态文档与部署版本可能差异很大。下表表示文档能力，实际客户端范围与测试证据另列在表后。

|能力|Emby|Jellyfin|默认策略|
|---|---|---|---|
|媒体、剧、图|用户 Items、Shows/{Id}/Seasons 和 Episodes、图片|Items、Shows/{seriesId}/Seasons 和 Episodes、图片|先授权选库，只读分页，图片跟随服务器访问权限|
|用户数据|UserItemDataDto|UserItemDataDto 和 GET UserItems/{itemId}/UserData|独立保存 Played、PlayCount、LastPlayedDate、PlaybackPositionTicks、Likes、Rating、IsFavorite。快照不能还原每次观看|
|已看和收藏|Users/{UserId}/PlayedItems/{Id}、FavoriteItems/{Id}|UserPlayedItems/{itemId}、UserFavoriteItems/{itemId}|都有 POST 和 DELETE。验证日期、重复调用副作用和回读后才开放|
|评分|Users/{UserId}/Items/{Id}/Rating 参数 Likes|UserItems/{itemId}/Rating 参数 likes|布尔偏好独立存，不能折算个人十分制|
|进度与数值评分|未从该静态规范确认通用编辑入口|POST UserItems/{itemId}/UserData 的 UpdateUserItemDataDto 含 PlaybackPositionTicks 和 Rating|Jellyfin 可做隔离实验，验证是否真正持久、缺省字段会否清零。两者的 Sessions/Playing/Progress 是播放会话，不模拟播放写历史|

### 客户端已接入范围和证据

2026-12-30 UTC。已看、收藏、电影进度和 Jellyfin 电影及剧集评分分别提供按批预览。每次只确认一个账号和一个字段的所选项。没有使用私人服务器或个人凭据。Emby 根据[认证说明](https://dev.emby.media/doc/restapi/User-Authentication.html)和静态规范做了 Ktor 模拟响应测试，又以 [4.10.3.0 官方 Linux 版](https://github.com/MediaBrowser/Emby.Releases/releases/tag/4.10.3.0) 做了真实协议验证。Jellyfin 使用仅监听回环地址的 12.4 测试实例、自签测试证书、隔离的信任库和临时用户。通过 Linux 桌面版的 Ktor 和 SQLDelight 实现访问，未关闭 TLS 验证。样片为本地生成的无声视频。

|操作|客户端策略|证据及局限|
|---|---|---|
|添加和移除账户|地址可含反向代理前缀。只对明确指定的 RFC 1918 IPv4 地址接受 HTTP。拒绝公网明文、内嵌凭据、查询参数和跳转。Emby 补齐 /emby。用户名和实例地址保存在设备上，令牌默认只在内存中，可单独开启记住登录。移除清除对应配置、绑定、海报缓存和断点|Emby 和 Jellyfin 均已验证登录、退出、重连和移除。离线退出无法让服务器撤销旧令牌。必要时从服务器管理页面撤销设备|
|电影、剧集和分集|按用户和库每次取最多 40 条。确认后写入本机，重新扫描不因远端缺失而删除。未编号、合并集及同页重复集号跳过。特别篇单独勾选|Emby、Jellyfin 各实测一个电影库和一个剧集库。以下为 Jellyfin 样例。S01E01 已看，S01E02 未看、续播 2 分钟。已确认两种状态落库。未测试真实大库吞吐|
|检查新增|从所选库首页开始只读检查。每批至多 20 页，列出新增、待核对、冲突及所在范围。手动预览时重新读取该页，默认全部跳过。确认后只导入本次选择，不改变原批量导入断点，不回写任何账户。|新增表示本机匹配结果为 NEW，不保证是最近上架。重复 ID、分页不连续或总数变化需刷新。没有稳定版本号时，等量换项可能漏检。|
|服务器主海报|仅在已关联电影或剧集上主动预览。先按登录用户复核条目与绑定，再请求 `GET /Items/{id}/Images/Primary`。认证信息只走请求头，禁用重定向。限制 5 MiB 的 JPEG 或 PNG，解码后需另行确认使用权和替换。仅限该绑定的本机缓存，不保存服务器图片 URL，不随备份导出。清缓存后从原关联行重新预览。退出账户、解绑或移除时清除相应封面。|Jellyfin 12.4 本机隔离实例用合成纯色海报做独立 HTTPS 协议探测。核对用户可读的电影后，以 `maxWidth=800&maxHeight=1200&format=Jpg` 请求主图，返回 200、JPEG、1,124 字节。Emby 通过客户端对已导入电影预览合成海报，解码为 320 × 480。两次均没有使用私人媒体或验证界面交互。|
|收藏|电影与剧集可逐项选择方向。推送前重新读取，按目标值 POST 或 DELETE，再 GET 核对。Emby 推送明确标记实验性|两种服务的电影均已验证设为收藏、拉取、取消收藏及回读。两种服务均已验证剧集收藏的发送、回读和拉取|
|电影或单集已看|两端都允许采纳已看，既有历史不变。两者可向服务器补标已看。Emby 确认时提示实验性写入。只在远端明确未看、零进度且能确定单用户会话时发送。客户端不发送取消已看请求|两种服务的电影均实际验证推送、回读、本机清除独立标记再拉取。服务器可能更新播放次数、时间，且会重置位置。参见 [PlaystateController](https://github.com/jellyfin/jellyfin/blob/v12.4/Jellyfin.Api/Controllers/PlaystateController.cs) 与 [BaseItem](https://github.com/jellyfin/jellyfin/blob/v12.4/MediaBrowser.Controller/Entities/BaseItem.cs)|
|续播位置|两端可采纳服务器位置。电影保留原始 ticks，本机编辑精确到秒。单集向下取整到分钟，比较时不覆盖同一分钟的更细进度。Jellyfin 可单独发送 PlaybackPositionTicks|通过客户端向 Jellyfin 12.4 写入电影 42 秒、单集 3 分钟，分别拉取再恢复为 0 秒、2 分钟。Emby 未确认独立写入口，不模拟播放|
|个人评分|仅 Jellyfin。电影和剧集比较 0 至 10 分的半分值，评分不使用社区分数。单独发送 Rating，不能用空值清除|Jellyfin 电影实测 7.5 与 8.5 分双向核对，写分会影响 Likes。参见 [UserItemData](https://github.com/jellyfin/jellyfin/blob/v12.4/MediaBrowser.Controller/Entities/UserItemData.cs)。剧集评分仅有协议覆盖。Emby 的 Likes 参数无法表示半分评分|
|历史|只保存本机明确录入的观看场次。已看与进度独立于观看历史|不能从服务返回的最近时间或次数还原完整历史。不会上传私人笔记|

### 2026-12-30 分集与剧集回读

使用两个独立回环测试实例、合成剧集、临时账户和新版桌面数据层，逐步检查 SQLite 与服务器回读值。此处检验的是实际协议与客户端事务，移动端界面和后台调度需另验。

|步骤|Emby 4.10.3.0|Jellyfin 12.4.0|
|---|---|---|
|同集号匹配|未确认时拒绝操作进度，确认绑定后保留本机标题与进度|相同|
|剧集收藏与评分|收藏写回、读取和拉取通过，未启用数值评分|收藏双向通过，评分由空写为 8.5 并回读，拉取保留笔记|
|已看|确认发送，清除本机独立标记，跳过，再确认拉取。保留 9 分钟进度，未创建观看场次|首集跳过再拉取，保留 9 分钟进度和历史。第二集进度从服务器拉取 2 分钟、推送 5 分钟。非零进度阻止补标，明确清零后确认补标并回读|
|解绑|解除第一集后不能再操作该集播放状态。第二集仍绑定|相同|

### 定时任务与安全边界

- 每个账户独立选择手动或定时检查。后台和前台检查只读取已绑定电影和剧集，保存来源快照、冲突、断点及日志。不自动导入新片，不自动跟随收藏，不自动补标。旧版自动写入设置随数据库升级移除。没有使用服务端增量令牌。
- 已看差异不形成冲突。手动预览只向明确未看的一侧建议补标，未知状态跳过。剧集只检查有绑定的分集，分页读取后按账号、剧集、远端分集 ID、标题及季集号复核，不按集序猜测旧记录。整剧不补标。
- 预览绑定当前连接。跳过或退出不会修改记录，确认时仅处理本批所选内容。写前重读，状态变化或已有远端进度时跳过推送。服务器写后回读，部分失败需要重新预览，后台不得重放。手动批次不会移动检查断点或改变定时计划。
- Emby 4.10.3.0 使用临时账号、禁用远程访问的本机实例、独立证书信任库和全新 SQLite 文件。电影导入后仅在本机补标，手动检查及跳过均保留远端未看。选中确认后远端已看，再清除本机独立标记并确认拉取，重复预览为空。剧集导入 S01E01 和 S01E02，确认首集补标及反向采纳，第二集保持未看。已验证的是 Linux 客户端的服务适配、同步及存储路径，不代表所有设备及服务版本。
- 断网恢复实测。为测试电影保留本机收藏、Emby 未收藏。停止测试服务后手动检查返回 `RETRY`，重启同一实例再检查返回 `SUCCESS`。两次都比对了本机完整电影记录，恢复后另行回读远端，收藏差异仍保留。未模拟移动操作系统杀进程。
- 实测 Emby 的 PlayedItems 成功响应只有播放状态等数据，可缺少 ItemId。缺失时只在 Emby 接受布尔真值，响应含错误 ID、空 ID、字符串真值或缺少 Played 时仍拒绝。Jellyfin 仍须返回匹配的 ItemId。所有路径在提交本机状态前再次读取原目标，避免首次已成功的写入被误报冲突并重复发送。
- Jellyfin 12.4 隔离实测中，定时及手动检查均未同步已看。跳过后再次预览仍有原建议。确认电影补标后服务器为已看，清除本机标记后再次确认可反向采纳。单集 S01E01 手动确认后在本机补标。S01E02 本机已看，远端仍保留两分钟续播位置。重复预览均未重复建议已完成的操作。
- SQLite 事务同时保存单条结果、冲突和游标。账户租约在每次提交后续期，异常退出后两分钟过期。取消保留断点，网络失败按 1、2、4 分钟递增，最多 60 分钟。实际重试受系统唤醒限制。每账户保留最近 20 次时间、类别和计数。明细按当前绑定展示。在独立 D-Bus 和临时 GNOME 密钥环中保存测试令牌后，新建凭据存储实例和后台任务，成功恢复 Jellyfin 12.4 会话并完成两个测试库的到期检查。该测试直接调用共享任务入口，未模拟移动系统唤醒。
- [Android WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work) 以唯一周期任务检查到期账户。[iOS BGAppRefreshTask](https://developer.apple.com/documentation/backgroundtasks/bgapprefreshtask) 由系统调度，过期时取消协程。两者都无法保证准点执行。桌面需要进程存活，托盘保留需用户选择。前台与工作任务共享租约，同一进程内 SQLDelight 提交会通知打开的列表。
- 令牌与服务类型、地址、实例、账户和本机配置标识绑定。Android 使用 Keystore 保护 AES-GCM 密钥，密文保存在 noBackupFilesDir。iOS Keychain 采用首次解锁后仅本机可用策略。桌面通过 JNA 调用 macOS Keychain、Windows Credential Manager 或 Linux libsecret。Linux 隔离密钥环实测了读写、覆盖、地址隔离、删除和服务不可用。没有明文回退。密码、令牌均不进入数据库、同步历史、工作参数或 JSON。
- 设备解锁后拥有同一用户权限的程序仍可能访问凭据。登录恢复需验证服务 ID、用户 ID 和名称。保留证书与主机名校验，拒绝重定向。服务拒绝登录后清除对应旧令牌，网络失败时保留，避免迟到的失败响应清掉新登录。

**一致性边界**。以服务类型、实例和用户 ID 识别账户。每次写入核对绑定、条目、个人状态及远端关键字段。两种服务补标已看还要读取当前会话列表并验证设备、会话和参与用户。没有横跨本机和服务器的原子事务，复核与远端写入之间仍可能发生竞态。写入超时或回读不符时提示结果未确认，重新比较才可重试。断点以库和账户隔离，核对上次分页边界可发现部分排序变化，不能保证发现所有重排。遇到变动可从头核对。

**平台权限**。[Android 17 且目标 API 37](https://developer.android.com/privacy-and-security/local-network-permission#android-17-enforcement) 通过服务器页按需申请局域网权限。iOS 使用 [NSLocalNetworkUsageDescription](https://developer.apple.com/documentation/bundleresources/information-property-list/nslocalnetworkusagedescription) 说明访问目的。移动端局域网授权及家庭代理环境仍需实机覆盖。

**局域网 HTTP**。仅接受 `10.0.0.0/8`、`172.16.0.0/12`、`192.168.0.0/16` 的标准十进制 IPv4 地址。默认 HTTP 端口为 80。不会从 HTTPS 自动降级，也不通过 DNS 判断地址可信。私网地址不保证网络可信，登录密码、令牌和媒体信息在 HTTP 链路上都可被读取或篡改。离开家庭网络后，同一个私网地址也可能指向别的设备。建议优先配置 HTTPS。

[iOS 17 起的 ATS](https://developer.apple.com/documentation/bundleresources/information-property-list/nsapptransportsecurity/nsexceptiondomains) 对这三个 CIDR 配置 HTTP 例外。[Android 网络安全配置](https://developer.android.com/privacy-and-security/security-config) 无法按 IPv4 网段匹配用户输入，系统层开启明文能力，由 Android 统一 Ktor 客户端的 `MediaTransportPolicy` 逐次检查。仅允许经媒体库适配器确认、且仍指向原服务器与路径前缀的 HTTP 请求。新增网络客户端必须复用此入口。WebDAV、平台登录、元数据和图片外链仍遵循既有 HTTPS 规则。

## 客户端存储与双媒体库

**决策**：Momently 永久仅作为客户端。第三方服务由用户选择和授权。下面为设计建议，未连接真实账号。

### 同一作品来自两台服务器

例如 Emby 报告某片已看，Jellyfin 报告未看，本地有独立评分。若同一可靠外部 ID、类型和版本均一致，可在一个本地详情页显示两份来源快照。加长版和院线版分别绑定，剧集另核集序。用户可查看和解除每条绑定。

- 首次导入显示两端差异，用户选择采纳某端或保留本地。未知、未看、无权限分别处理。不得相加两端播放次数，或把快照直接还原为多次观看事件。
- 记录变更来源。导入、恢复、设备间合并都不默认产生外部写回。每个目标账号均需独立预览、确认、提交和回读。Emby 的已看标记即使已经采纳到本机，也不能自动转发到 Jellyfin。
- 两端互不等待。一端成功、另一端离线时分别显示结果，只重试失败目标。退出账户清理其令牌与私有缓存，保留个人记录。按服务实例和用户隔离游标，按库和字段分别保存同步基线。

### 便携存储、GitHub 与 WebDAV

1. **本机数据**。设备独立持有 SQLite。通过系统文件选择器导出加密或明文 JSON 和允许备份的附件。禁止把活动数据库、WAL 或 SHM 文件放进共享同步目录。
2. **可选备份**。支持本机目录、用户单独授权的 GitHub 私有数据仓库及 HTTPS WebDAV。默认排除图片缓存、受限元数据、服务器地址、凭据和任务队列。默认在客户端加密，密码由用户保管。私有仓库仍有历史版本，删除当前文件不保证历史消失。
3. **跨设备合并**。应用通过独立的共享版本指针同步，逐字段三方比较，按用户确认的结果提交。时钟不决定谁覆盖谁。见[设置与验证边界](../VAULT.md)。
4. **可行性边界**：[GitHub Free](https://docs.github.com/en/get-started/learning-about-github/githubs-plans)有私有仓库，但免费不代表容量或频率无限。[仓库限制](https://docs.github.com/en/repositories/creating-and-managing-repositories/repository-limits)建议生成文件存放在 Git 之外，另需遵守[可接受使用政策](https://docs.github.com/en/site-policy/acceptable-use-policies/github-acceptable-use-policies)。因此暂不推荐高频推送、全库二进制快照或大量图片。若评估小规模文件版本管理，[Contents API](https://docs.github.com/en/rest/repos/contents)更新需原文件 blob SHA，遇 409 重新读取并检查冲突；逐文件调用不能视为跨文件事务。需实测授权最小范围、历史增长、隐私、离线冲突和恢复成本，条件不合适则保留通用文件导出。

## Wikidata 分字段预览

电影和游戏先由用户确认 QID。点击补全按钮才向 [Wikibase Action API](https://www.mediawiki.org/wiki/Wikibase/API) 发送该 QID，请求 `wbgetentities` 的 claims。再按用途选取至多 50 个关联 ID，一次获取首选语言与回退语言的标签。不会上传笔记、评分或本机 ID。候选来自社区维护的 [CC0 结构化数据](https://www.wikidata.org/wiki/Wikidata:Copyright)，需人工核对作品、地区和发行版。

- 电影使用 P1476、P136、P577、P57 和 P161，分别对应标题、类型、日期、导演及部分演员。游戏另取 P178、P123 和 P400。跳过弃用声明、缺失值、非公历、不确定日期和精度不足一天的日期。可选多种平台和多个发布日期时，用户指定一个具体版本。字段只填入表单空白处，仍需手动保存。
- 关联 Wikidata 的游戏可单独查询 P1733 和 P5794，生成 Steam 与 IGDB 的候选页面。仅接受合法编号或页面短名。确认前再次核对本机 QID 和原有页面关联。全程不使用 Steam 或 IGDB 的应用密钥，也不复制图片。
- 公开 GET 实测 Q49740 的 claims 和中英文标题返回 HTTP 200，第二次标签请求返回 36 个关联项。属性名也经实体接口核对。该单例不代表六类游戏的覆盖率。离线测试覆盖字段映射、语言回退、不精确日期、跨类隔离及过期关联保护。


## 2026-12-30 作品身份核对

- 游戏。用户主动提交已关联的 Steam AppID 或 IGDB slug，通过 [Wikidata 搜索语法](https://www.wikidata.org/wiki/Help:Searching) 按 P1733 或 P5794 查找。最多复核 5 个候选的实际声明。实测 Steam 620 与 IGDB portal-2 均可找到 [Q279446](https://www.wikidata.org/wiki/Q279446)。不会据此猜测 DLC、重制、版本或产权。用户确认时再次比对本地绑定。无命中可回到标题搜索。
- 音乐。[MusicBrainz API](https://musicbrainz.org/doc/MusicBrainz_API) 按录音 ID 分页浏览发行版，使用艺术家署名、日期、地区和消歧信息展示版本。选定后核对发行 ID，查找完全相同的 recording ID，使用介质与曲目的正整数 position。实测录音 `738ce955-61a0-4202-bef5-e0d23dc2f9e6` 位于[这一发行版](https://musicbrainz.org/release/96930a7f-b711-41ad-9bae-14c95f8e784c)第 1 碟第 7 首。重复出现时由用户选择。只填写空白表单，保存前在事务内确认该录音仍然有效。封面获取与发行查询分别授权、分别操作。
