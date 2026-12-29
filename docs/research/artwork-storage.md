# 图片存储与恢复

## 结论

用户选择本机文件后，Momently 将 JPEG 或 PNG 按原始字节复制到应用私有的持久数据目录。用户可以移动外部文件。移除封面只删除应用副本，清理缓存保留副本。卸载应用或删除数据目录可能使副本丢失，应另存备份。保留原始字节也会保留 EXIF 等私人信息。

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
4. 清理缓存删除下载文件和预览。系统也可能随时移除它们。原图存在时可按需重建预览。远端文件缺失时显示占位，用户主动重新下载。预览与下载均不进入个人原图备份。

## 依据与适用范围

- [Android 应用专属存储](https://developer.android.com/training/data-storage/app-specific)和 [Apple 文件系统指南](https://developer.apple.com/documentation/foundation/using-the-file-system-effectively)均区分持久文件和系统可回收文件。
- [XDG Base Directory](https://specifications.freedesktop.org/basedir-spec/latest/)定义数据和缓存根目录。[Microsoft 应用数据指南](https://learn.microsoft.com/en-us/windows/apps/develop/data/store-and-retrieve-app-data)区分本地数据与缓存。这里的 Windows 实现是 JVM 桌面程序，自行管理 LocalAppData 下的子目录。
- [Immich 的备份文档](https://docs.immich.app/administration/backup-and-restore/)将不可替代的用户文件和数据库列为恢复所需的数据，缩略图可重建。Momently 借鉴这一区分，不引入服务器。
- [SQLite 的历史 BLOB 基准](https://www.sqlite.org/intern-v-extern-blob.html)指出结果受文件尺寸、硬件和数据库页大小影响。选择文件存储的主要理由是生命周期、可单独清理和原始文件备份。性能仍需按目标设备实测。
