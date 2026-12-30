# 截图、备份与合并交付记录

交付分支 `agent-c/vault-gallery` 包含主线 `9f17ca4`、资料库分支 `3cc43ef`、平台分支 `3239883`。新库与升级库目标均为 SQLDelight 40。请先在独立测试目录验证，旧版客户端无法识别新增数据，测试期间请勿共用个人同步目标。

## 接口和验收边界

| 范围 | 已交付和复核入口 | 待验收或尚未实现 |
| --- | --- | --- |
| C1 备份契约 | 迁移 31–39。保留旧表，读入历史备份时隔离扩展字段。个人记录、艺人、专辑、剪辑、账号持有、游戏资料来源、TVmaze 季集映射见 `BackupTest`、`MusicCatalogMigrationTest`、`JournalMappingTest`。 | 文件路径、服务器凭据、私有资料映射和导入去重表留在本机。独立导入同一服务器事件时仍须由来源端提供可共享的稳定事件 ID。 |
| C2 原件 | `MediaLibrary.screenshots` 提供多图、会话关联、去重、缩略图、回收站和最后引用清理。见 `ScreenshotStoreTest`。 | 通用封面等其他角色仍为单槽。旧版单张截图保留在原面板。 |
| C3 画廊 | [导入及归类](SCREENSHOTS.md)。在图片存储中使用，游戏宿主可调用 `ScreenshotGallery`。见 `ScreenshotGalleryTest`。 | Windows 拖放、Android 分享、iOS 文档服务和读屏待实机。游戏详情宿主接入由平台分支处理。 |
| C4 完整备份 | [完整 ZIP 操作和格式限制](COMPLETE_ARCHIVE.md)。`exportComplete`、`reviewComplete` 支持选定作品和整库。见 `CompleteArchiveTest`、`LargeScreenshotArchiveTest`。 | 桌面及 Android 提供入口。iOS 未接 ZIP。只向空库恢复。 |
| C5 补图 | [批量补图](COVER_REVIEW.md)。扫描、手选保护、确认、暂停及重试见 `BatchCoverReviewTest`。 | SteamGridDB 只提供已关联游戏的公开来源页。未下载受限图片，未用真实密钥测试。 |
| C6 原图交换 | `OriginalExchange.reviewOriginals` 仅支持明确选择的加密目标。截图同内容封面也从普通含图备份排除。见 `OriginalTransferTest`。 | 仅补空位，已有图片不自动替换。摘要无法辨别截图的裁剪、转码或其他衍生图片。 |
| C7 发现变更 | [手动与前台检查](DEVICE_MERGE.md)。`VaultWatchTest`、`JournalRefreshTest`、`JournalPointerTest` 覆盖退避、旧预览和模拟服务。 | 前台检查限已开启的预览。系统后台仍仅运行用户已启用的定时备份。未接入全局变更通知。 |
| C8 冲突 | 双 SQLite 库核对同一 Steam 商品、评分和笔记、独立会话、截图隔离、别名与重放。见 `SteamJournalTest`、`JournalCatalogTest`。 | 跨平台版本和来源不明确的记录分别保留。真实多端网络竞争见 C11。 |
| C9 工作目录 | 桌面备份设置展示实际打开的数据库和原件占用。只读预检权限、嵌套、目录内容及容量。见 `DesktopWorkingDirectoryTest`、`DesktopDirectorySafetyTest`。 | 未接入停写、复制、自动切换和重开库。新目录应先用完整备份在空库恢复。磁盘满使用注入容量模拟。 |
| C10 版本保留 | 历史版本页可预览最近 5、10、30 份和临时保护选择。`VaultRetention.previewRetention` 复核指针、清单、块和摘要，保护被引用的祖先。见 `RetentionTest`。 | 仅本次预览。无持久固定、删除、自动清理、试恢复或整库原地回滚。 |
| C11 设备验收 | [双设备检查步骤](COMPLETE_ARCHIVE.md#隔离验证)。使用隔离数据库、合成图片和模拟 HTTP。 | 未使用真实 Windows、Android、iOS 设备及专用私有 GitHub、HTTPS WebDAV 目标。 |

## 升级和恢复

1. 升级前在旧版保留整个工作目录的离线副本。关闭应用和后台任务后再复制。不要孤立复制运行中的数据库或 WAL。
2. 数据库升级会依次创建截图表、别名、艺人及专辑资料、剪辑、持有记录、季集映射、服务端本机映射、游戏资料来源和私有图片标记。既有艺人和专辑的名称唯一约束会解除。升级后核对历史、同名条目、外键和图片。
3. 个人记录 JSON 仍用版本 1，含图记录用版本 2，新字段提供缺省值。完整 ZIP 使用独立版本 `Momently.Complete.1`。旧数据可读，新格式应在本次集成或更新的客户端使用。新同步不会主动删除历史版本里的旧字段。
4. 常规同步保留本机游戏 ID，截图按该 ID 继续关联。只在显式完整备份中迁移截图。恢复后核对数量、游戏、会话和图片校验值。目录切换、故障处理与凭据范围见[版本备份说明](VAULT.md)。

## 隔离环境复核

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

## 最后合入后的定向回归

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
