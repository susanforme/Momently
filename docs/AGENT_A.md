# 本地库改动与联调清单

> 本文记录当时的分支和验证结果。现行开发版只打开当前版本的库，已移除旧库升级和旧格式转换。参见[项目规范](../AGENTS.md)。

开发分支 `agent-a/local-library`，基线 `9f17ca4`。本轮使用独立的临时 SQLite 库。**合入迁移和备份支持前，只在新建测试库体验。** 当前分支无法安全升级既有库，也不能依靠旧版备份完整还原新增的业务对象。禁止以清库代替升级。

## 按场景验收

|任务|已实现与可复测路径|自动化证据|仍需验证|
|---|---|---|---|
|A1 旧字段|四类详情不再展示和编辑旧扩展值。仅旧字段命中的词搜索为空，保留原表数据与标签。|CustomFieldsUiTest、CustomFieldsTest、BackupTest|C 处理旧值的冲突展示与新同步排除，验证双端恢复。|
|A2 原页搜索|在剧集详情按 Ctrl/⌘ K，输入游戏名，用上下键和回车打开。关闭游戏回到原剧集。桌面直接输入，手机从底栏或详情进入。Ctrl/⌘ F 仍用于分类。|InlineSearchTest、LibrarySearchTest、SearchMemoryTest、SearchPagingUiTest、ShelfFocusTest|真机输入法、手势、放大字体与读屏。|
|A3 本机索引|搜索名称、正式笔记、平台、版本、季集、标签、艺人别名、独立专辑、来源编号和可见资料。隐去逐次活动笔记、文件标识、旧字段及失效快照。|SearchIndexTest、SearchPagingTest、LocalMetadataSearchTest|没有独立的截图元数据表。原件、路径和缩略图不进索引。跨进程换库后需显式重建。|
|A4 统计|记录页选择年、月或 ISO 周，按类别、作品或平台下钻。只有有日期的事件进入周报，未知日期和商店累计值单列。|ActivityPeriodTest、ActivityOverviewTest、ActivityEditionsTest|商店累计值走 B 的接口，实际账号的区间数据仍需提供方验证。|
|A5 电影|本地或已关联的在线候选可直接添加版本。版本分别存时长、续播、文件标识和服务绑定。观看时选择版本，历史可改归属。主动刷新 TMDB 前对照两份资料，确认后只写来源快照。|MovieEditionTest、MovieEditionUiTest、TmdbFlowTest|真实令牌、授权海报和服务端回写另测。旧的未指定版本进度保留在作品上。|
|A6 季集|详情核对原播、特别篇和 DVD 编号。可拆分、合并、解绑再匹配。身份优先于标题、日期和编号。|EpisodeMappingTest、EpisodeMappingFlowTest、TvMazeEpisodesTest|TVmaze 使用现有候选。TMDB 季集资料与授权剧照由 B 提供，映射界面还需接入这些在线候选。|
|A7 音乐|独立创建同名艺人、空专辑、多碟与不同发行版。整张收听、专辑评价、收藏、移除和恢复独立于曲目。|MusicCatalogTest、MusicCatalogUiTest、MusicReleasesTest|头像目前引用已有歌曲的艺人图片。原件导入、换库与同步需 C 接入。|
|A8 性能|[混合库基准与复测命令](research/search-pages.md)列出设备、逐词首屏与全量、打开库、索引数组和编辑延迟。|一万和十万条的全量顺序、首屏、同名跨页、过期请求及旧词均有校验。|桌面 JVM 测试进程不含渲染耗时。手机尺寸截图来自 Compose 桌面测试，仍需发布构建与真机复测。|

## 给 B 的本地入口

- 电影用 `MovieLibrary.saveEdition(movieId, expected, EditionDraft(...))` 创建或校验旧快照后更新。返回本地 UUID。TMDB ID 只标识电影。已有服务绑定使用 `EditionBinding(profileId, remoteId)`，须指向本片且无同步冲突。对一个版本调用 `setEditionPosition`、`addEditionWatch`，不清除其他版本的进度。已有观看可用 `assignEdition` 调整。文件字段只存用户输入的本地引用。
- 使用 `SeriesLibrary.mappings` 观察已绑定身份。将标准化资料传给 `SeriesEntry.compareEpisode(candidate, links)`。确认后调用 `apply(seriesId, candidate, localEpisodeIds, expected)`，传空集合解绑。外部身份由来源、作用域、顺序、外部 ID 组成。季与集的标题、原名、简介、演职员、日期和授权图片引用分开。不要把临时图库 URL 当成图片引用。
- 使用 `MusicLibrary.saveArtist` 和 `saveAlbum` 的返回 ID 构造 `RecordingSelection`，再调用 `saveRecording` 或 `attachRelease`。合作艺人按显式 ID 关联。同名无法确定时交给用户选择。整张收听用 `saveAlbumListen`，不要生成曲目事件。
- `GameLibrary` 可实现 `PlatformActivitySource`。区间使用去重且互不重叠的切片，跨日先按记录时区拆分。累计分钟传 `lifetimeMinutes`，未知传 null，零传 0，更新时间不作为活动日期。跨平台只合并显式标记的平台或版本关系。
- 详情搜索仅使用本机快照，不能在输入、选中或打开搜索结果时发起资料抓取。来源刷新须保持用户标题、评分、评论、封面及观看记录。

## 给 C 的表与恢复约定

表定义在 [SQLDelight 业务查询目录](../data/src/commonMain/sqldelight/app/momently/db/)。本分支未更改迁移、备份、同步和原件存储代码。

|表定义|身份、外键与迁移注意事项|
|---|---|
|[MovieEditions.sq](../data/src/commonMain/sqldelight/app/momently/db/MovieEditions.sq)|movie_edition.id 为本地 UUID，同一影片内版本名 NOCASE 唯一，服务账号与条目二元组唯一。viewing_edition 以观看 ID 为主键。只允许同片关联。删除版本不能删观看。旧记录无映射，不要猜测院线版。|
|[EpisodeMapping.sq](../data/src/commonMain/sqldelight/app/momently/db/EpisodeMapping.sq)|episode_mapping 以剧集 ID、来源、作用域、顺序、外部 ID、集 ID 为联合主键。每个目标一行。验证本地集隶属该剧。同一外部身份的目标集合应整体核对。|
|[Music.sq](../data/src/commonMain/sqldelight/app/momently/db/Music.sq) 与 [MusicCatalog.sq](../data/src/commonMain/sqldelight/app/momently/db/MusicCatalog.sq)|移除艺人名称及同艺人专辑标题的唯一约束，保留既有 ID 和所有署名、主曲目与追加发行引用。music_artist_profile、music_album_profile 分别以艺人和专辑 ID 为主键。头像引用歌曲，失去引用时置空。music_album_listen.id 为事件稳定 ID，sequence 仅用于本机排序。专辑和收听事件各有独立移除时间。|
|[Search.sq](../data/src/commonMain/sqldelight/app/momently/db/Search.sq)|无持久化索引表。普通 SQLDelight 写入提交后失效。原地恢复、合并或绕过驱动的外部写入提交后调用 `MediaLibrary.rebuildSearchIndex()`，下一次查询重建。整库替换要先关闭旧句柄并重开，搜索会话随之重置。|

设备端可用 `CompositionLocalProvider(LocalDeviceSettings provides host)` 包住现有设置界面或根组件。实现 `DeviceSettings.UpdateNotice` 与 `DirectorySettings` 即可挂载更新提示和目录控件。没有提供方时不显示空入口。权限、路径持久化和实际更新由 C 的实现管理。

### 联测样本

1. 运行 `DesktopLibraryTest.upgradesVersionOneAndPersistsEditsWithoutReplacingHistory`。升级前影片 m、观看 w、评分 17，升级后应能读出并编辑，二次打开 ID 与评分不变。当前缺少 viewing_edition，须统一补齐上述表和索引后重跑。
2. 在两端将同一次观看分别指向影院版与加长版。应报告归属冲突，不得复制观看。只改续播的设备不得覆盖另一端的个人影评。默认同步不携带私有文件引用、服务账号或图片路径。
3. 一端把同一外部集拆给本地 E1、E2，另一端改绑 E3。核对目标集合后仍保留各集历史。跨剧 ID 和过期快照必须拒绝，失败回滚。
4. 两个同名艺人和同标题专辑分别创建、分别录入收听。旧歌曲历史与署名不改，删除一张后另一张仍可查。恢复后应按原 ID 回来，不能按名称合并。
5. 旧备份里仅扩展值含 solo，另有正式标签 Coast。恢复后前者无命中，后者可查。默认设备同步不传旧字段及任何截图信息。恢复后的来源过期、被移除或断开后，不得再从全库查到其内容。

## 交互截图

真实 Compose 组件与隔离样本库。手机栏为 390 × 844 窄屏测试窗口，无真机系统栏或软键盘。映射截图只截取对话框的绘制层。

|操作|桌面|手机尺寸|
|---|---|---|
|检索四种媒体|[输入框下方的结果](research/agent-a/desktop-search.png)|[全屏搜索层](research/agent-a/phone-search.png)|
|查看 2025 年第 1 周|[跨年活动](research/agent-a/desktop-statistics.png)|[部数、次数与平台](research/agent-a/phone-statistics.png)|
|核对 DVD 集号|[分栏选择](research/agent-a/desktop-episode-mapping.png)|[歧义核对](research/agent-a/phone-episode-mapping.png)|

## 跨分支验证

- 在独立副本组合 A `af571a6` 和 B `48268ee`，两方的 `PlatformActivity.kt` 内容相同。11 项数据层和 8 项共享层用例通过，包含临时的真实仓储联测。将 Steam 累计分钟从 720 刷新为 745，2024-12-30 手记 15 分钟，2025-W01 仍只有 15 分钟。零值保留，未知值不补零。移除作品及恢复后统计正确。没有访问真实商店账号。
- A `46e4884` 与 B `5ef3a3a` 的合并树检查无文本冲突。两方分支保持独立。季集候选可从 B 的 `ScreenSeasonDetails.catalog()` 转为 `EpisodeCatalog`，再传给 `CatalogEpisode.asMapping`。附加演职员与简介时应检查来源授权与过期策略。不能将只读预览剧照落入本机档案。

- A `46e4884` 与 B `5ef3a3a` 的 TMDB、季集映射联测 8 项通过。TMDB 用模拟服务覆盖确认更新、个人字段保护和图库预览，未使用真实凭据。
- 最后以 A `f6677ba` 和 B `3239883` 生成临时合并树，未修改双方分支。40 项数据层及 17 项共享层测试通过，失败与跳过均为零，包括上述游戏累计时长用例、搜索、电影版本、剧集、音乐、TMDB 和快捷记录。Android 共享代码编译通过，合并副本中的 1,529 对中英文资源通过检查。

## 构建与回归记录

本地分批运行各模块测试，采用各自一次完整运行的 XML 计数。后续修复的定向复测和跨分支联测单列，不重复计入。

|测试任务|通过|失败|跳过|
|---|---:|---:|---:|
|data 桌面|291|1|0|
|media 桌面及 Android 主机|14|0|0|
|shared 桌面|179|0|0|
|shared Android 主机|4|0|0|
|desktopApp 单元测试|3|0|0|
|合计|491|1|0|

唯一失败为上述旧库升级。后续新增独立艺人、空专辑的全库搜索跳转，并加强焦点、分类搜索词保持的检查。定向回归通过。修正 Kotlin/Native 的数组查找后，19 项搜索测试和 3 项原页搜索及快捷记录测试通过，Android 共享代码编译通过。中英文资源共 1,436 对。单独执行 commonMain 元数据编译时，已有 ArtworkFiles.kt 与 vault/LocalStore.kt 无法解析 Okio 的 FileSystem.SYSTEM，这两个文件不在本次改动中。

|平台|已核实|待确认|
|---|---|---|
|Linux|桌面分发包可启动，窗口可见。独立空库创建和 SQLite quick_check 通过。Xvfb 使用后备渲染。|CI 的旧库升级失败。|
|Windows|首轮 CI 跑到 JVM 数据与界面测试。|旧库升级失败。快捷记录在切换分类时超时，已改为等待编辑器关闭并滚动到控件，待新版 CI。|
|macOS|Intel 与 Apple Silicon 均跑到桌面数据测试。|均因旧库升级用例失败。|
|Android|本地调试包和测试 APK 构建通过。首轮 CI 已在模拟器进入设置。|自动化脚本仍在等待旧的合并标题。已改为检查自动搜索、TMDB 连接和四类选项，待新版 CI。|
|iOS|首轮设备构建暴露 JVM 专有的数组二分查找，已改用公共 Kotlin 实现。|本机无 Xcode。设备链接和模拟器结果以新版 CI 为准。|

[首轮 CI](https://github.com/susanforme/Momently/actions/runs/52682118652) · [修复后五端 CI](https://github.com/susanforme/Momently/actions/runs/52683229041)。工作流按平台分队列，未把待运行项目计为通过。
