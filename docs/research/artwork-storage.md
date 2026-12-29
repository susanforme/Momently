# 图片存储与恢复

## 结论

用户选择本机文件后，Momently 将系统文件选择器交付的 JPEG 或 PNG 字节原样复制到应用私有的持久数据目录。用户可以移动外部文件。移除封面只删除应用副本，清理缓存保留副本。卸载应用或删除数据目录可能使副本丢失，应另存备份。副本可能包含 EXIF 位置信息。文件选择器或云文档服务也可能提供已经处理过的版本，无法保证它与相机拍摄文件逐字节相同。参见 [Android 照片位置权限](https://developer.android.com/training/data-storage/shared/media#location-info-photos)。

远程图片只在用户明确选择下载并应用后缓存。来源、作品关联、尺寸和内部文件标识保存在 SQLite。文件名使用本机随机 UUID，绝对路径和凭据不进入图片记录。远端返回 URL 本身不授予离线或再分发许可。使用者需要确认保存权限，不能保证缓存一直可用。

| 平台 | 持久目录下的原图 | 可清理目录 |
|---|---|---|
| Android | filesDir/originals | cacheDir/artwork |
| iOS | Library/Application Support/Momently/originals | Library/Caches/Momently/artwork |
| macOS | ~/Library/Application Support/Momently/momently.db.originals | ~/Library/Caches/Momently/artwork |
| Windows | %LOCALAPPDATA%/Momently/momently.db.originals | %LOCALAPPDATA%/Momently/Cache/artwork |
| Linux | $XDG_DATA_HOME/momently/momently.db.originals | $XDG_CACHE_HOME/momently/artwork |

Linux 默认数据和缓存根目录分别为 ~/.local/share 和 ~/.cache。桌面自选数据库路径时，原图和缓存分别使用相邻的 .originals 和 .cache 目录。

## 一致性与缓存

1. 先在目标目录写临时文件，关闭后原子移动到新文件，再通过短事务切换文件标识。提交成功后才删除旧文件。写入或提交失败时保留上一张图。数据库与文件系统没有跨介质原子事务，强制终止可能留下无引用文件。
2. 升级时只保留旧的本机原图分块用于迁移。每张图成功写盘并更新引用后，在同一数据库事务中删除对应暂存分块。远端链接保留，旧的可再下载字节丢弃。
3. 下载和预览分开维护最近访问顺序，分别设 32 MiB 和 64 MiB 的文件字节预算。预览最长边 480 像素，等比缩放为 PNG。首次生成后列表重新进入时优先读取预览。渲染结束重新核对文件标识，避免覆盖新封面。
4. 预览文件头正常但无法解码时，会从当前仍可用的源图重建一次。期间若选图变更、移除或过期，丢弃旧结果。清理缓存删除下载文件和预览。系统也可能随时移除它们。原图存在时可按需重建预览。远端文件缺失时显示占位，用户主动重新下载。预览与下载均不进入个人原图备份。

## 依据与适用范围

- [Android 应用专属存储](https://developer.android.com/training/data-storage/app-specific)和 [Apple 文件系统指南](https://developer.apple.com/documentation/foundation/using-the-file-system-effectively)均区分持久文件和系统可回收文件。
- [XDG Base Directory](https://specifications.freedesktop.org/basedir-spec/latest/)定义数据和缓存根目录。[Microsoft 应用数据指南](https://learn.microsoft.com/en-us/windows/apps/develop/data/store-and-retrieve-app-data)区分本地数据与缓存。这里的 Windows 实现是 JVM 桌面程序，自行管理 LocalAppData 下的子目录。
- [Immich 的备份文档](https://docs.immich.app/administration/backup-and-restore/)将不可替代的用户文件和数据库列为恢复所需的数据，缩略图可重建。Momently 借鉴这一区分，不引入服务器。
- [SQLite 的历史 BLOB 基准](https://www.sqlite.org/intern-v-extern-blob.html)指出结果受文件尺寸、硬件和数据库页大小影响。选择文件存储的主要理由是生命周期、可单独清理和原始文件备份。性能仍需按目标设备实测。

## 下载许可和过期

Momently 对本机导入和在线图片采用不同规则。用户选择在线图片前要核实来源许可。下载响应还要通过以下检查。这里的七天是产品选择的保留上限，不能用来推断图片的使用权。

- 公开图片和经过认证的服务器海报统一检查最终响应。遇到 `no-store` 拒绝保存。当前没有条件重验证或仅展示未经变换图片的流程，因此 `no-cache` 和 `no-transform` 也拒绝。个人设备可使用 `private` 缓存，私有服务器海报不进入备份。
- 优先取 `max-age`，结合 `Date` 和 `Age` 扣除已消耗的时间。未声明 `max-age` 时检查 `Expires`。无明确期限时本机最多保留七天，有明确期限时取更短的一项。无效、冲突或到期的时间不能用来延长缓存期限。点击应用时再核对一次。HTTP 指令依据 [RFC 9111 第 4.2 节](https://www.rfc-editor.org/rfc/rfc9111#section-4.2)和[第 5.2.2 节](https://www.rfc-editor.org/rfc/rfc9111#section-5.2.2)。
- 打开数据库、检查用量和读取图片时执行到期检查。列表和详情观察中的远程图片到期会失效。关闭的客户端没有常驻清理进程，磁盘文件可保留至下一次检查。失效删除下载、衍生缩略图与缓存索引，保留来源引用。用户可主动重新下载，无后台抓图。
- 在「设置」查看三类文件分别占用的字节。系统回收文件后可刷新。清理缓存需要确认。断电或删除失败留下的未索引缓存会在用量页提示，可重试清理。清理缓存不删除任何本机原图。
- 服务器海报的使用确认绑定到当次登录、媒体库绑定与预览原文。在两次操作之间退出、换号、重新绑定或令牌失效均不能沿用上次预览。离线清除本机登录也会清理该账号的私有海报，远端会话可能仍有效。

## 原图完整性与修复

应用为每份新导入、从备份恢复或由数据库分块迁出的原图保存字节数和 SHA-256。校验记录随图片关联在同一 SQLite 事务中写入或移除。校验值用于发现意外损坏，无法证明备份来源可信，也无法防止有人同时改写内容和校验值。不会把校验值当成媒体 ID。不同作品可分别管理相同的配图。

1. 打开「设置 → 图片存储」或点击「刷新」，按文件类型和大小发现缺失、空文件、超限与长度异常。不批量读取原图。
2. 点击「检查原图」才逐张读取并核对已有校验值。旧文件可能没有登记校验值，此时只能检查可读性和大小，不能追溯历史内容。列表加载优先使用可重建的缩略图，列表显示正常并不代表原图完好。
3. 查看有问题的作品、图片用途与回收站状态。先恢复已移除作品，再打开详情 → 封面，选中相应用途，重新选择文件并确认更换。检查本身不删除关联，不下载图片，不把缓存提升为原图。作品、评分和历史都保留。
4. 导出带图备份和恢复时串行保护数据库关联与文件操作。缺少原图或校验失败会终止带图导出，可以先导出不带图的记录，再处理原图。旧版无校验值的图片备份会在预览中提示。损坏、断电或权限变更可能留下没有数据库引用的文件，清理缓存不会移除原图目录下的孤立文件。

## 怎样备份

只导出默认 JSON 可以恢复个人记录，不能恢复自选配图。需要在另一台设备恢复原图时，选中导出原图与公开资料。图片在 JSON 内使用 Base64，整个文件上限为 16 MiB。超出后应把来源文件单独保存，并使用默认 JSON 备份个人记录。应用不会把下载目录、缩略图、私有服务器图或登录信息打入备份。整库恢复当前要求空库。系统备份独立于应用导出，例如 iOS 的 Application Support 可能随设备备份，详见 [Apple 文件系统概览](https://developer.apple.com/library/archive/documentation/FileManagement/Conceptual/FileSystemProgrammingGuide/FileSystemOverview/FileSystemOverview.html)。明文备份含私人信息，请勿放进公开代码仓库。

## Linux 打包应用验证

在独立的 Xvfb 显示器上启动打包应用，使用 10 张本机原图的演示数据库副本。先在海报墙加载列表，再从「设置 → 图片存储」确认清除缓存，最后回到电影列表。校验时只操作测试目录。

| 检查项 | 本次结果 |
| --- | --- |
| 旧数据库内的原图分块与新文件逐字节对比 | 10 张全部相同，迁移暂存表为 0 行 |
| 清理前 | 10 张原图共约 7.2 MiB，可见区域已生成 8 张预览，共约 2.1 MiB |
| 确认清理后 | 缓存目录 0 个文件，10 张原图的 SHA-256 均保持不变 |
| 重新进入列表 | 预览文件和缩略图索引均恢复到 8 项 |
| SQLite 检查 | 完整性正常，未发现外键违例 |

删除旧分块后，SQLite 可以重用已释放的页，数据库文件不会立即缩小。应用没有在启动时自动执行 [VACUUM](https://www.sqlite.org/lang_vacuum.html)，避免迁移后再次重写整个库和额外占用临时空间。新导入图片直接写文件。此测试只覆盖 Linux 桌面演示数据，没有测量移动设备的系统回收行为。

另取演示库副本，核对 10 张原图的登记摘要。只改动其中一张封面的最后一个字节，文件仍为 841,432 字节。刷新时没有误报大小异常，手动检查准确定位到对应电影的封面。将该字节还原后，在同一窗口复查通过。
