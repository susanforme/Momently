# 游戏平台导入与核对

游戏 → 添加 → 从平台导入。保留原有本机和在线搜索、未购买作品与手动入口。Steam 可用个人 Web API Key 和 SteamID64 查询可见游戏，选择记住才在成功校验后保存。断开仅删除本设备凭据。Epic 可选择 Legendary 输出或本机安装清单。桌面选择授权目录后只读取符合名称的清单。安装信息不能证明拥有，也没有可信的游玩时长。没有时长的项目显示未知。

读取时可以取消，失败可以重试、改选文件、换账号，拒绝访问或空结果不影响原记录。预览按身份匹配，支持搜索、批量选中安全项、单条跳过和全部取消。时长倒退或与已有场次重叠需逐项明确选中，歧义身份先修正。提交时禁用重复操作并复核，变化后需重读。确认后展示结果，打开详情核对各版本和最近快照，新增可移入回收站。已有时长更新没有整批撤销。

移动端支持系统返回，桌面支持 Esc、Tab、空格。可滚动列表中整行可选，读屏提供来源、状态、时长与选择语义。密钥不出现在 URL、保存状态或日志。

[Steam Web API 授权](https://partner.steamgames.com/doc/webapi_overview/auth) 允许 x-webapi-key 请求头。[GetOwnedGames](https://partner.steamgames.com/doc/webapi/IPlayerService) 仅返回账号可见的内容。[Epic Ecom](https://dev.epicgames.com/docs/epic-games-store/services/ecom/ecom-overview) 无法据此确认可访问他人的整库及累计时长。按 [Legendary list --json](https://github.com/derrod/legendary/blob/master/legendary/cli.py) 的主条目读取，嵌套 DLC 不当成独立本体。禁止读取启动器凭据。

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
