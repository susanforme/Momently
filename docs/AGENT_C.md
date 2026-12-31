# 截图、备份与合并交付记录

> 本文记录当时的分支和验证结果。现行开发版只打开当前版本的库，已移除旧库升级和旧格式转换。参见[项目规范](../AGENTS.md)。

本轮从主线 `db7281f` 继续推进 C10 和 C11。此前的 `agent-c/vault-gallery` 包含主线 `9f17ca4`、资料库分支 `3cc43ef`、平台分支 `3239883`。新库与升级库目标均为 SQLDelight 40。请先在独立测试目录验证，旧版客户端无法识别新增数据，测试期间请勿共用个人同步目标。

## 接口和验收边界

| 范围 | 已交付和复核入口 | 待验收或尚未实现 |
| --- | --- | --- |
| C1 备份契约 | 迁移 31–39。保留旧表，读入历史备份时隔离扩展字段。个人记录、艺人、专辑、剪辑、账号持有、游戏资料来源、TVmaze 季集映射见 `BackupTest`、`MusicCatalogMigrationTest`、`JournalMappingTest`。 | 文件路径、服务器凭据、私有资料映射和导入去重表留在本机。独立导入同一服务器事件时仍须由来源端提供可共享的稳定事件 ID。 |
| C2 原件 | `MediaLibrary.screenshots` 提供多图、会话关联、去重、缩略图、回收站和最后引用清理。见 `ScreenshotStoreTest`。 | 通用封面等其他角色仍为单槽。旧版单张截图保留在原面板。 |
| C3 画廊 | [导入及归类](SCREENSHOTS.md)。在图片存储中使用，游戏宿主可调用 `ScreenshotGallery`。见 `ScreenshotGalleryTest`。 | Windows 拖放、Android 分享、iOS 文档服务和读屏待实机。游戏详情宿主接入由平台分支处理。 |
| C4 完整备份 | [完整 ZIP 操作和格式限制](COMPLETE_ARCHIVE.md)。`exportComplete`、`reviewComplete` 支持选定作品和整库。见 `CompleteArchiveTest`、`LargeScreenshotArchiveTest`。 | 桌面及 Android 提供入口。iOS 未接 ZIP。只向空库恢复。 |
| C5 补图 | [批量补图](COVER_REVIEW.md)。扫描、手选保护、确认、暂停及重试见 `BatchCoverReviewTest`。 | SteamGridDB 只提供已关联游戏的公开来源页。未下载受限图片，未用真实密钥测试。 |
| C6 原图交换 | `OriginalExchange.reviewOriginals` 仅支持明确选择的加密目标。截图同内容封面也从普通含图备份排除。见 `OriginalTransferTest`。 | 仅补空位，已有图片不自动替换。摘要无法辨别截图的裁剪、转码或其他衍生图片。 |
| C7 发现变更 | [同步预览](DEVICE_MERGE.md)及[已保存位置的定时检查](VAULT.md#检查已保存位置的同步变更)。单独授权后只读配置与同步指针。退避和待处理状态保存在本机。 | 系统允许的后台任务优先处理到期备份。提示位于版本备份与同步页面。未做系统通知。 |
| C8 冲突 | 双 SQLite 库核对同一 Steam 商品、评分和笔记、独立会话、截图隔离、别名与重放。见 `SteamJournalTest`、`JournalCatalogTest`。 | 跨平台版本和来源不明确的记录分别保留。真实多端网络竞争见 C11。 |
| C9 工作目录 | [桌面迁移](VAULT.md#下次启动时迁移)。预检、可撤销计划、下次启动独占复制、校验、试开、重建搜索索引和切换失败后保留原库。 | 环境变量指定路径时只预检。磁盘满用注入容量模拟。未在 Windows 与 macOS 实机验证卷权限和文件锁。 |
| C10 版本保留 | [加密版本另存](VAULT.md#将选定版本另存为加密归档)、[桌面试恢复与回滚](VAULT.md#桌面试恢复与回滚)。启动时创建安全快照，重新挂接匹配游戏的本机截图。 | 不物理删除原链，不释放源空间。回滚通过切换工作库完成。移动端未开放整库切换。 |
| C11 设备验收 | [Steam 离线冲突到完整恢复](DEVICE_ACCEPTANCE.md)。使用隔离数据库、合成图片和模拟 HTTP。 | 未使用真实 Windows、Android、iOS 设备及专用私有 GitHub、HTTPS WebDAV 目标。 |

## 升级和恢复

1. 升级前在旧版保留整个工作目录的离线副本。关闭应用和后台任务后再复制。不要孤立复制运行中的数据库或 WAL。
2. 数据库升级会依次创建截图表、别名、艺人及专辑资料、剪辑、持有记录、季集映射、服务端本机映射、游戏资料来源和私有图片标记。既有艺人和专辑的名称唯一约束会解除。升级后核对历史、同名条目、外键和图片。
3. 个人记录 JSON 仍用版本 1，含图记录用版本 2，新字段提供缺省值。完整 ZIP 使用独立版本 `Momently.Complete.1`。旧数据可读，新格式应在本次集成或更新的客户端使用。新同步不会主动删除历史版本里的旧字段。
4. 常规同步保留本机游戏 ID，截图按该 ID 继续关联。只在显式完整备份中迁移截图。恢复后核对数量、游戏、会话和图片校验值。目录切换、故障处理与凭据范围见[版本备份说明](VAULT.md)。

## 首轮隔离环境复核

第一轮集成代码 `aa97947` 含资料库 `2215d4f` 和平台 `5ef3a3a`。使用 Linux、JDK 21 和合成数据。所有测试计数按运行目标单列。

| 检查 | 结果 |
| --- | --- |
| SQLite 3.53.1 从 v1 迁移到 v40 | 6/6。事务内外分别检查新升级、已有业务表、补索引、重复迁移、级联及外键。 |
| `:media:desktopTest` 与 `:media:testAndroidHostTest` | 分别 9/9。Android 仅 JVM 宿主测试。 |
| `:data:desktopTest` | 357 项，356 通过，0 失败。普通进程跳过独立密钥环用例。另在临时私有 D-Bus 和 GNOME 密钥环中运行 `DesktopVaultTest`，3/3 通过，包含跳过项。 |
| `:shared:desktopTest` 指定测试 | 67/67。覆盖画廊、补图、备份、合并、音乐目录、季集映射、活动和服务器界面。 |
| 合入后的附加桌面界面测试 | `DeviceSettingsTest`、`MovieEditionUiTest`、`TmdbFlowTest`、`InlineSearchTest` 共 4/4。 |
| `LargeScreenshotArchiveTest`，已计入数据层 | 1,000 个不同的合成 PNG，共 1,107,024,000 字节。加密 ZIP 为 1,107,798,023 字节。空库预览无写入，确认恢复后逐项比较 SHA-256、记录 ID、游戏及会话关联，全部一致。 |
| `python3 .github/check-translations.py` | 1,560 对中英文资源一致。 |

复跑命令如下。大样本测试需要至少 4 GiB 临时空间。桌面测试需可写的用户缓存目录。密钥环用例的隔离方式见仓库 CI 的 Linux 步骤。

```sh
MOMENTLY_LARGE_ARCHIVE=1 ./gradlew :media:desktopTest :media:testAndroidHostTest :data:desktopTest \
  :shared:desktopTest --tests '*Screenshot*' --tests '*Vault*' --tests '*Backup*' \
  --tests '*BatchCover*' --tests '*CoverBatch*' --tests '*MusicCatalog*' \
  --tests '*EpisodeMapping*' --tests '*ActivityEditions*' --tests '*ServerScreen*' \
  :androidApp:compileDebugKotlin
```

## 首轮合入后的定向回归

`2ffb07e` 合入资料库 `3cc43ef` 和平台 `3239883`。桌面 `DesktopBackupFiles` 同时实现 `BackupFiles`、`CompleteFiles`、`StoreFolderPicker` 和 `ScreenshotPicker`。该轮针对新增接口及相邻功能复测，计数与前表有重叠。千张大样本在上一轮执行。

- 数据层 28/28。覆盖商店导入、搜索索引、Emby 进度、图片交换、Steam 合并、完整备份、季集映射及目录预检。
- 共享界面 34/34。覆盖行内搜索、平台导入、游戏资料、截图画廊及服务器设置。桌面应用测试 3/3。
- 中英文资源 1,630 对。Android `:androidApp:assembleDebug` 通过，APK v2 调试签名通过校验。检查了包内截图分享提供方的授权范围，未在设备安装或分享文件。

```sh
./gradlew :data:desktopTest --tests '*StoreLibrariesTest' --tests '*SearchIndexTest' \
  --tests '*EmbyPositionTest' --tests '*OriginalTransferTest' --tests '*SteamJournalTest' \
  --tests '*CompleteArchiveTest' --tests '*JournalMappingTest' --tests '*DesktopWorkingDirectoryTest' \
  :shared:desktopTest --tests '*InlineSearchTest' --tests '*PlatformImportTest' \
  --tests '*GameCatalogFlowTest' --tests '*ScreenshotGalleryTest' --tests '*ServerScreenTest' \
  :desktopApp:test :androidApp:assembleDebug
```

## 本轮设备与备份回归

在 `9924c5e` 上依次提交桌面迁移 `9b79207`、版本保留设置 `d11bb0c` 和同步检查 `0ea2891`。Linux 环境定向运行 110 项测试，全部通过，无跳过。

- 媒体模块桌面 9 项、Android JVM 宿主 9 项。另用两个 JVM 验证同一目录的互斥与释放后重新获取，未计入 110 项。
- 数据层桌面 56 项、共享界面桌面 26 项、桌面应用 10 项。覆盖同步指针消失、保留设置过期、迁移失败回退。
- 中英文资源 1,649 对通过检查。Android 调试包构建成功，APK v2 签名通过验证。iOS 后台入口已改动，未在 Linux 编译。
- 磁盘满使用模拟容量。Windows、macOS、Android 和 iOS 实机行为以及专用私有 GitHub 和 HTTPS WebDAV 目标仍待验证。保留设置仅在本机保存，不执行版本删除或整库原地回滚。

```sh
./gradlew :media:desktopTest :media:testAndroidHostTest :data:desktopTest \
  --tests '*ClosedLibraryCopy*' --tests '*Desktop*Directory*' --tests '*Retention*' \
  --tests '*Watch*' --tests '*JournalVault*' --tests '*JournalPointer*' \
  --tests '*JournalRefresh*' --tests '*OriginalTransfer*' --tests '*CompleteArchive*' \
  :shared:desktopTest --tests '*Vault*' --tests '*DeviceWatchSettings*' \
  --tests '*RetentionScreen*' --tests '*DesktopMoveUi*' --tests '*BackupScreen*' \
  :desktopApp:test :androidApp:assembleDebug
python3 .github/check-translations.py
apksigner verify --verbose androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

## 加密归档、回滚与双库联测

基线为 `db7281f`。以下均使用临时目录、合成媒体记录及图片。未使用真实远端或用户工作库。

- C10 加密归档。通过 `VaultRetention.localArchives()` 枚举本机归档，`RetentionReview.archive` 仅为已核验的加密选择提供。目标独立加密，按备份时间重新建立父链。覆盖策略或头变化、重复内容、损坏的未选中祖先、跨流访问和暂存目录冲突。未执行物理清理。
- C10 桌面。通过 `BackupVault.verifyDesktopRecovery` 试恢复，再经独立授权调用 `stageDesktopRecovery`。切换前复制最新工作库作为安全快照。通过 `reattachDesktopScreenshots` 保留截图关联及隐私标记。测试覆盖重启后的检索、保留确认后的编辑、额外文件、撤销、篡改、意外计划、试开失败及空文件拒绝。未覆盖真实磁盘写满、断电和系统权限撤销。
- C11 见[两项自动化验收及真机步骤](DEVICE_ACCEPTANCE.md)。GitHub 与 WebDAV 请求经过模拟服务。双库预览使用同一批本机版本文件。真机验证仍需 Windows 与 Android 设备、专用私有仓库及 HTTPS WebDAV 测试位置。

定向复测命令如下。

```sh
./gradlew :media:desktopTest :media:testAndroidHostTest :data:desktopTest \
  --tests '*DeviceAcceptance*' --tests '*DesktopRecovery*' --tests '*DesktopScreenshotRecovery*' \
  --tests '*Retention*' --tests '*ClosedLibraryCopy*' --tests '*JournalVault*' \
  --tests '*JournalPointer*' --tests '*JournalRefresh*' --tests '*SteamJournal*' \
  --tests '*CompleteArchive*' --tests '*OriginalTransfer*' --tests '*RemoteVaultStore*' \
  :shared:desktopTest --tests '*RecoveryTools*' --tests '*Vault*' --tests '*DeviceWatchSettings*' \
  --tests '*RetentionScreen*' --tests '*DesktopMoveUi*' --tests '*BackupScreen*' \
  :desktopApp:test :androidApp:assembleDebug
python3 .github/check-translations.py
apksigner verify --verbose androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

代码提交 `f0e0e98` 在 Linux 上定向验证 117 项，0 失败、0 错误、0 跳过。媒体桌面及 Android JVM 宿主各 9 项，数据层桌面 54 项，共享界面桌面 28 项，桌面应用 17 项。初次编译期间补充了归档列表接口并重新编译。首次界面测试在固定页头错误执行了滚动，修正为直接点击后重跑 28 项全部通过。1,668 对中英文文案检查通过。Android 调试包构建成功并通过 APK v2 签名校验。未在本机编译 Apple 目标。
