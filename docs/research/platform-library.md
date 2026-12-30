# 游戏平台导入与核对

游戏 → 添加 → 从平台导入。保留原有本机和在线搜索、未购买作品与手动入口。Steam 可用 Steam 令牌扫码，或用个人 Web API Key 和 SteamID64 查询可见游戏，选择记住才在成功校验后保存。断开仅删除本设备凭据。Epic 桌面可在已配置并获授权的客户端上使用系统浏览器登录。各端也可选择 Legendary 输出或本机安装清单。桌面还可以从本人选择的 Heroic 数据目录读取本机游玩时长。安装信息不能证明拥有，也没有可信的游玩时长。没有时长的项目显示未知。

读取时可以取消，失败可以重试、改选文件、换账号，拒绝访问或空结果不影响原记录。预览按身份匹配，支持搜索、批量选中安全项、单条跳过和全部取消。时长倒退或与已有场次重叠需逐项明确选中，歧义身份先修正。提交时禁用重复操作并复核，变化后需重读。确认后展示结果，打开详情核对各版本和最近快照，新增可移入回收站。已有时长更新没有整批撤销。

移动端支持系统返回，桌面支持 Esc、Tab、空格。可滚动列表中整行可选，读屏提供来源、状态、时长与选择语义。密钥不出现在 URL、保存状态或日志。

[Steam Web API 授权](https://partner.steamgames.com/doc/webapi_overview/auth) 允许 x-webapi-key 请求头。[GetOwnedGames](https://partner.steamgames.com/doc/webapi/IPlayerService) 仅返回账号可见的内容。[Epic Ecom](https://dev.epicgames.com/docs/epic-games-store/services/ecom/ecom-overview) 无法据此确认可访问他人的整库及累计时长。按 [Legendary list --json](https://github.com/derrod/legendary/blob/master/legendary/cli.py) 的主条目读取，嵌套 DLC 不当成独立本体。禁止读取启动器凭据。

## Steam 扫码登录

在 Steam 手机应用的「Steam 令牌」中扫描另一台设备上由自己发起的二维码，核对设备、账号与位置后确认。二维码在本机生成，请勿转发。当前设备无法扫码时仍可用个人 API Key。扫码与个人 API Key 相互独立。社区客户端使用的接口可能被平台调整或停用。

- 参照 [Playnite 的 Steam 读取路径](https://codeberg.org/CrowIsTaken/PlayniteExtensions/src/branch/main10/source/Libraries/SteamLibrary/Services/PlayerService.cs)和 [SteamKit 的扫码会话](https://github.com/SteamRE/SteamKit/tree/master/SteamKit2/SteamKit2/Steam/Authentication)。在本机向 Steam 发起名为 Momently 的二维码会话。按服务端间隔轮询，等待上限约三分钟，二维码更新后只展示新码。取消或退出时停止等待。过期、需额外协议确认、授权失败时可重试或改用密钥。
- 仅使用这次授权返回的访问令牌，向固定的 Steam HTTPS 主机请求该账号的 GetOwnedGames。根据 playtime_forever 读取累计分钟。请求禁用重定向，不记录带授权参数的 URL，不保存 Cookie 或刷新令牌。未提供时长的条目保留未知状态。Steam OpenID 只能确认身份，扫码成功后仍需 Steam 授予读取权限。

## Epic 本机时长

[Epic 官方说明](https://www.epicgames.com/help/epic-games-store-c-32735058/tutorials-c-31292734/can-i-view-my-epic-games-library-on-the-epic-games-website-a19747728)明确网站不展示游戏库。[交易记录](https://www.epicgames.com/help/epic-games-store-c-32735058/tutorials-c-31292734/how-can-i-find-my-purchase-history-with-epic-games-a18163688)仅用于核对购买，累计时长可以在[启动器的游戏库](https://www.epicgames.com/help/epic-games-store-c-32735058/launcher-support-c-36403860/how-to-check-your-play-time-in-the-epic-games-launcher-a10319123)查看。Momently 不提取网页 Cookie、启动器令牌或其他应用的登录数据。

已使用 Heroic 的桌面用户可以从「游戏 → 从平台导入 → Epic Games」选择 Heroic 数据目录，预览游戏和本机累计时长。多个账号使用各自的目录和固定库标识，留空时标识为 `heroic`。Heroic 的本机历史按游戏保存，无法从同一个目录分离曾使用过的多个账号。时长可能与 Epic 云端不同，确认前请核对。返回可放弃预览，确认后不支持整批撤销。再次导入时重新选择同一目录，累计值不会相加。

- 文件夹选择器在用户点击后才定位常用目录。Windows 通常为 `%APPDATA%/heroic`，macOS 为 `~/Library/Application Support/heroic`，Linux 为 `~/.config/heroic`，Flatpak 为 `~/.var/app/com.heroicgameslauncher.hgl/config/heroic`。
- 仅匹配 [Heroic 游戏资料](https://github.com/Heroic-Games-Launcher/HeroicGamesLauncher/blob/f6bc4108b984afd87f5de59153f24f93acf21324/src/backend/storeManagers/legendary/library.ts#L690-L724)所在的 `legendaryConfig/legendary/metadata/*.json` 和 [本机分钟数](https://github.com/Heroic-Games-Launcher/HeroicGamesLauncher/blob/f6bc4108b984afd87f5de59153f24f93acf21324/src/backend/launcher.ts#L294-L302)所在的 `store/timestamp.json`。按 app_name 匹配 totalPlayed，不以标题推断。资料缓存可能包含过期条目，不能证明当前所有权。没有对应时长时保留未知，明确为零时显示零。
- 不保存目录路径，不启动外部程序，不依赖 Heroic 或 Legendary 运行时。目录或历史文件无效时重新选择，也可以继续导入 .item 清单或 JSON。移动端不含目录读取代码。

## Epic 桌面登录

桌面使用 Kotlin、系统浏览器和项目已有的 Ktor。无需安装额外客户端、解释器或嵌入式网页组件。Android 和 iOS 不打包 Epic 授权回调、服务请求、账号时长解析或相关登录文案。移动端仍支持 Steam 扫码、个人密钥和两家商店的文件导入。

**可用性限制**　[Epic 公开的 OAuth 授权](https://dev.epicgames.com/docs/web-api-ref/authentication)可确认账号身份。[Ecom 的授权范围](https://dev.epicgames.com/docs/web-api-ref/ecom-web-apis)围绕具体产品。没有找到只凭普通 Epic 账号就能让第三方读取跨发行商整库和时长的公开授权方式。仅适用于已获 Epic 批准使用相应服务的客户端。尚未用此类客户端完成真实账号端到端验证。

普通用户无需申请客户端。未配置客户端时隐藏新登录入口，不显示密钥配置步骤。此前保存且仍有效的会话可以继续检查或移除。配置格式通过仅表示可以尝试登录。

1. 客户端所有者须确认 Epic 接受回调 `http://127.0.0.1:47631/epic/callback`，并授权该客户端访问相关接口。仅在自己控制的设备上向应用进程提供 `MOMENTLY_EPIC_CLIENT_ID` 和 `MOMENTLY_EPIC_CLIENT_SECRET`。不要填入个人密码、其他应用的凭据，或把共享密钥编入发行包。没有授权时使用文件导入。
2. 选择 Epic Games 并在系统浏览器中登录。仅在本次登录期间监听本机回环地址，校验请求地址和一次性的随机 state，收到回调、取消或五分钟超时即关闭。授权码只向 Epic 令牌服务兑换。禁止 HTTP 重定向，不向第三方转发凭据。
3. 参照 [Playnite 的 Epic 读取逻辑](https://codeberg.org/CrowIsTaken/PlayniteExtensions/src/branch/main10/source/Libraries/EpicLibrary/EpicLibrary.cs)，从 Epic 的 Library Service 分页读取游戏和累计秒数，按 artifactId 和 appName 匹配。按需向目录服务补全标题，排除私有沙箱、虚幻引擎资源、附属内容和模组。totalTime 向下取整为分钟。时长请求失败会终止检查，单款缺少时长时仍为未知。
4. 授权被拒绝或浏览器不可用时可取消、重试或改用清单导入。若浏览器已关闭，回到 Momently 取消即可。取消前不会写入游戏记录。

## 本机记住登录

- Steam 和桌面 Epic 默认仅使用本次登录。勾选记住登录后，只有读取游戏库成功才将该商店的账号、访问令牌和失效时间存入系统安全存储。各商店各保留一份，Steam API Key 单独保存。临时登录不会替换此前保存的会话。不保存刷新令牌或密码。Epic 本机缓存期限最长一天，仍以平台授权的较早失效时间为准。
- 回到导入页，可对已保存账号直接同步、重新登录或忘记登录。授权过期或被拒绝时重新登录。网络失败不删除凭据。忘记登录只影响本机缓存，浏览器本身的登录状态由系统浏览器管理。
- 每次同步仍需核对并确认。两家平台只提供累计快照，不据此生成带日期的游玩场次。关闭或按 Esc 可取消本次检查，确认后的快照变更不能整批撤销。

## 统计与多端交接

- 可直接粘贴标准 Steam 个人主页或 17 位 ID。自定义主页仅取名称，交 [ResolveVanityURL](https://partner.steamgames.com/doc/webapi/ISteamUser#ResolveVanityURL) 换取数字 ID。两步只访问固定 Steam API 主机。Steam 文件可选单个 appmanifest_数字.acf，或者填写本人的 17 位 SteamID 后选择 GetOwnedGames JSON。没有 ID 的安装清单仅作本机归类。Epic 可用自定库标识隔离账号。安装清单和文件来源需重新选取刷新。
- 游戏以商店和产品 ID 派生稳定默认条目 ID，关联到既有记录时继续用原记录 ID。商店账户、产品 ID 共同确定唯一累计快照，同一账户多机读到的值不相加。不同作品即使同名也不会自动合并。在游戏详情将其他商店版本关联为「其他平台」或「版本」，再按连通分组汇总。重制和 DLC 的关系不加入总计。某版本已有可信平台累计值时手动场次只保留在历史，未知累计值不抹掉已知时长。
- 沿用 agent-a/local-library 的 PlatformActivitySource 契约。storeActivity 只给出本机已确认的 lifetimeMinutes 和空 intervals。按天记录的手工场次仍走原有会话流。CSV 和工作簿的累计分钟优先使用商店数据。没有已知时长的导入条目导出为空白。
- 给目录和画廊使用的键是 Game.id、Game.holdings[].item 的 store 与 externalId。Steam 为数字 AppID，Epic 为 CatalogNamespace 和 CatalogItemId 以冒号连接。截图按产品和版本归属，无需账号或密钥。Steam 图标是来源引用。授权策略与其他图片见[游戏资料](game-catalog.md)和[影视资料](tmdb-scenes.md)。
- JSON 备份对游戏新增 holdings 和 origins，包含来源账号标识、产品身份、更新时间、累计分钟及资料来源。个人 API 密钥、服务器账号令牌和原始响应均不进入备份。请按个人数据保护交换文件。在设备端同一列表发生不同更改时使用当前冲突预览，避免静默取较大值。媒体服务器的账号映射与已导入事件凭证保留在连接设备。

## Schema 交接

本分支针对新库开发。迁移序号由存储分支统一分配。将下列 .sq 文件首个具名查询之前的 DDL 纳入统一迁移，各段仅执行一次。主表为既有 game_entry、server_profile 和 music_song。已将四段依次应用于测试库的现有 30 项迁移之后，SQLite 完整性与外键检查通过。该检查不代表旧开发库已自动升级。

|SQLDelight 文件|新表|关联和删除|
|---|---|---|
|GameHoldings.sq|game_holding|以商店、账号、产品为主键，实际删除游戏时清除|
|GameCatalog.sq|game_fact_origin|游戏与字段唯一，实际删除游戏时清除|
|ServerMusic.sq|server_music|实例账号与音轨 ID 唯一，删除连接只解除本机映射|
|ServerHistory.sq|server_event|实例账号与完成事件 ID 唯一，删除连接清除本机去重凭证|

## 导入后的批量补全

Steam 导入成功后可按本批 AppID 查询 Wikidata。此操作需要主动发起。按顺序读取并显示进度，每次最多 20 个作品。只在唯一结果与详情二次核对 AppID 都一致时列出候选。一次核对本页所选项，可取消勾选、跳过本页或关闭窗口。已有值与个人记录永远保留。提交前逐项复核本地资料和绑定，失败项保留原值并计数。限流停止该页查询，可重试。误选字段可在详情编辑。键盘和读屏可逐行查看作品和全部建议值。

## 合并时的搜索与目录核对

- 供本地搜索索引采用的公开字段包括商店、产品编号、原名和已采纳的资料。用 game_holding.game_id 和 game_fact_origin.game_id 回到本地作品，同一作品在结果中只出现一次。排除账号、服务器地址、凭据、未采纳候选及已移入回收站的条目。音乐搜索继续按本地曲目、艺人、专辑建立索引。
- 合并 A 的独立艺人和专辑后，服务器导入遇到重名时复用唯一的来源绑定，否则停留在核对页。合并时需将发行版查询切换到排除已删除专辑的 matchingAlbums，确认同名、回收站和曲目绑定后再验证完整备份与恢复。
