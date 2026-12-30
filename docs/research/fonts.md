# 五端字体设置

核对日期为 2026-12-30，项目基线为 Compose Multiplatform 1.13.0、Kotlin 2.4.10。下面的仓库链接固定在查阅的提交。提交日期只说明仓库快照时间。

## 官方文档与社区代码

|资料|实际做法|Momently 的处理|
|---|---|---|
|[Kotlin 字体资源](https://kotlinlang.org/docs/multiplatform/compose-multiplatform-resources-usage.html#fonts)与 [JetBrains Skiko 资源实现](https://github.com/JetBrains/compose-multiplatform/blob/68f7214b0aca617ea51bcdfe012e9214681f17a8/components/resources/library/src/skikoMain/kotlin/org/jetbrains/compose/resources/FontResources.skiko.kt)|随包字体由资源系统按字重加载，底层有异步加载、默认字体与缓存标识|保留 Schibsted 作为 Stitch 标题，四类媒体共用 Material 3 的字号和行高|
|[Spotube iOS](https://github.com/team-spotube/spotube/blob/4f6b0c433c02f4423675760f90a76acf75ff488b/composeApp/src/iosMain/kotlin/org/spotube/spotube/core/ui/theming/engine/PlatformFont.ios.kt) 与 [JVM](https://github.com/team-spotube/spotube/blob/4f6b0c433c02f4423675760f90a76acf75ff488b/composeApp/src/jvmMain/kotlin/org/spotube/spotube/core/ui/theming/engine/PlatformFont.jvm.kt)|将字节、标识、字重和样式传给平台字体 API|由平台实现解码。用户文件可能重复使用相同名称，Skia 注册别名取内容 SHA-256，替换前先验证|
|[Jewel 字重族](https://github.com/JetBrains/intellij-community/blob/aaaf4fbe6dbbfb28a2d4cf8266a49b9f6fb6070e/platform/jewel/int-ui/int-ui-standalone/src/main/kotlin/org/jetbrains/jewel/intui/standalone/InterFont.kt)和 [SimpleX 桌面主题](https://github.com/simplex-chat/simplex-chat/blob/55fd5cdf9dd304d248080679865f2ea90007096d/apps/multiplatform/common/src/desktopMain/kotlin/chat/simplex/common/ui/theme/Type.desktop.kt)|同家族字重单独声明，emoji 处理随系统而异|内置字重沿用设计稿。用户文件首版只保留一份，缺字与合成字重效果取决于平台及字库|
|[Android 14 非线性缩放](https://developer.android.com/about/versions/14/features#non-linear-font-scaling)与 [Compose 字体](https://developer.android.com/develop/ui/compose/text/fonts)|Android 14 起支持非线性放大到 200%，不同字号放大比例不同|先缩放主题的 sp 字号、行高和字距，保留系统换算与触控目标。只在布局断点使用近似字号比例|
|[OpenType 表结构](https://learn.microsoft.com/en-us/typography/opentype/spec/otff)|单字体目录、表范围、对齐和校验和有明确约束|读取最多 32 MiB 的单一 TTF 或 OTF 轮廓字库，检查结构和校验，再交给系统或 Skia 解析|

## 用户路径与边界

设置 → 外观 → 字体与字号。可选 Stitch、系统、衬线、等宽，或从系统文件选择器导入一份本机字体。字号为 90%、100%、110%、120%、130%、150%。标题、正文和标签即时响应。需要数字对齐的评分、曲号及快捷键提示保留等宽。预览中英混排，缺少的字形由当前渲染器处理。部分设置控件始终使用系统字体，避免导入不合适的字体后无法恢复。

- 本地文件仅从用户明确选择的可信位置导入。不会下载、同步、导出或在其他应用中安装字库。请确认有权在设备上使用。TTC、WOFF、WOFF2、纯位图字库和多文件字重包不在首版支持范围。可变字体没有单独的轴控件。
- 先校验和解码，再通过临时文件替换应用副本。取消、损坏或写入失败时保留旧副本。首屏采用可用字体，不阻塞数据库启动。自定义字体不可读时回退到 Stitch，可重试、重新导入或移除。重置恢复 Stitch 与 100%，保留本机字体。移除只删除应用副本。
- Android 使用系统文档选择器及 [noBackupFilesDir](https://developer.android.com/identity/data/autobackup)，API 29 起直接从内存构造字库，26–28 使用应用私有临时文件描述符。iOS 使用文档选择器和 [Application Support 的备份排除标志](https://developer.apple.com/documentation/foundation/urlresourcekey/isexcludedfrombackupkey)。三桌面使用原生文件对话框与应用数据目录。字体文件和偏好均不进入媒体 JSON 或 CSV。
- 仍需真机比较各平台的简繁中文、生僻字、emoji、混合脚本、屏幕阅读器与最大系统字号。仅认得文件格式不能保证字体含指定字符，也不能保证文件可信。

## 2026-12-30 验证记录

- Linux JVM 下，将系统、随包和另取的 Noto Sans CJK SC 字体按文件内容去重，共 444 份。逐一调用应用的校验和解码入口，334 份 TrueType、109 份 CFF 轮廓字体加载成功。NotoColorEmoji.ttf 仅含位图，按预期被拒绝。此样本只覆盖本次测试环境。
- Noto Sans CJK SC Regular 的 OTF 文件为 16,437,364 字节。直接检查「中文游戏电影电视音乐」的每个字符均有非零字形编号。同族 Schibsted 的两个文件解码为 600、700 字重且注册标识不同。
- 从 Linux 成品的系统选择器导入 DejaVu Serif，切到 130%，再选择损坏的 TTF。应用报告失败，已有副本逐字节不变。替换为上述 OTF，切到 150%，移走源文件并重新启动，偏好、渲染和应用副本均保留。取消移除仍能使用，确认移除回到 Stitch 并保留 150%。原始文件内容不变。
- Android 与 iOS 还需要在真机上验证系统选择器、文件授权、低内存恢复和大字布局。Linux 上的字体样本通过率不能直接推算到其他字体引擎。
