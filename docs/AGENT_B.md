# 平台游戏库、元数据与媒体服务器

基线为 main 的 9f17ca4。在独立分支 feat/agent-b-platforms 开发。所有导入须预览并确认，定时检查和后台不提交个人变更。文中列出的测试在 Linux 桌面执行，使用隔离数据库与可复现样本。实机、服务探针和用户账号验证分别列出。

|任务|可用路径|回归用例|限制或待验项|
|---|---|---|---|
|B1 平台入口|游戏 → 添加 → 从平台导入，已记住 Steam 时可检查更新。可选、跳过、取消和重试。输入标题后保留本机、目录和商店搜索。|PlatformImportTest、UnifiedAddTest|商店搜索链接需浏览器，未购买作品不能当成已拥有。|
|B2 合计|游戏详情按平台与版本关系汇总。未知、零值、手工场次与平台累计分开。|GameHoldingsTest、GameRelationsTest、CsvExportTest、WorkbookTest|样本中 12 + 3 + 5 小时重复导入仍为 20，Steam 改为 13 后为 21。Epic 的 3 小时仅为领域样本。跨商店需确认版本关联。|
|B3 Steam|Steam 个人主页或 ID 加个人密钥。可选安全保存，也可读授权 JSON 或桌面安装清单。|StoreLibrariesTest、GameHoldingsTest|GetOwnedGames 和自定义主页解析用模拟响应，待个人账号验证。私密或缺失不删记录。|
|B4 Epic|桌面选择 Manifests，或自行提供 .item 和 Legendary 游戏清单。|StoreLibrariesTest、PlatformImportTest|未获可验证的整库与累计时长直连能力。Windows 启动器目录待真机验证。|
|B5 资料|Steam 导入后分批按 AppID 补缺。单项可在详情按版本选择来源，保留个人内容与字段出处。|GameCatalogTest、GameCatalogFlowTest、PlatformImportTest|只对精确身份提供批量建议。限流或身份不符时保留原值。|
|B6 服务与图片|Wikidata、IGDB、RAWG、MobyGames 资料查询，SteamGridDB 四种图片候选。|GameCatalogTest、GameCatalogFlowTest|个人授权成功链路待验。PCGamingWiki、Giant Bomb 仅有网页入口。图片候选不代表缓存授权。|
|B7 TMDB|电影与剧集详情查看别名、外部 ID、图库、季集与剧照。|TmdbTest、TmdbCatalogTest、TmdbFlowTest|模拟接口验证。真实授权账号及 A 分支分集映射入口待联合验证。|
|B8 服务器音乐与历史|浏览音乐库、核对音轨。历史仅支持授权事件文件，按服务器、用户和事件 ID 去重。|ServerMusicTest、ServerApiTest、ServerScreenTest|只读 Audio 页不含孤立艺人和无曲目专辑。无全量历史重建、私有评价写回。|
|B9 服务器同步|Emby 4.10.3.0 电影和单集断点单独确认写回。保留 Jellyfin 进度和评分操作。|EmbyPositionTest、ManagedServersTest、ServerRunnerTest、ServerScreenTest|两种临时服务均做过独立 HTTP 实测。Emby 评分写入有副作用，已禁用。后台唤醒与多设备并发待真机验证。|

## 联调

- A 使用 PlatformActivitySource.platformActivity 和 ScreenSeasonDetails.catalog()。后者的 CatalogEpisode 交给 A 的 asMapping(catalog)，由用户确认映射，不能只看编号。合并时切换专辑查询并检查独立艺人、专辑、回收站及备份。
- C 见[四组新表与备份交接](research/platform-library.md)。当前仅用新库。原件写入、跨设备策略、截图画廊与正式迁移由 C 统一处理。没有提交 .sqm 或修改启动入口。
- 以 A 的 2215d4f 做交叉检查。中英文各 1,529 个资源名无冲突。合并表结构在空 SQLite 库可建立，完整性和外键检查通过。此处没有合并分支，也未在联合版本运行客户端。
- [游戏元数据及图片权限](research/game-catalog.md) · [影视来源与图片](research/tmdb-scenes.md) · [音乐事件文件及隔离实例实测](research/server-b.md)

## 本轮验证范围

Linux 下按任务选跑 data 的 160 项和 shared 的 36 项桌面测试。共 196 项通过，0 失败，0 跳过。包含导入取消与重复、时长重叠、账号隔离、版本变化、写回前后校验、风险确认、游戏资料、TMDB、备份和表格回归。Android Debug APK 构建完成，压缩包完整性、APK v2 签名和 16 KB 对齐检查通过。五端运行以对应提交的 GitHub Actions 和设备实测为准。
