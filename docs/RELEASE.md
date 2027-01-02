# 从指定分支打包与发布

打开 [Release Momently](https://github.com/susanforme/Momently/actions/workflows/release.yml) → **Run workflow**。在 **Use workflow from** 选择分支。该分支也需要包含工作流与打包脚本。构建锁定点击时的提交 SHA，期间继续推送不会混入本次产物。仅允许分支，版本填数字三段，如 `0.1.0`，不带 v。受 MSI 限制上限为 `255.255.65535`。

**所有平台复选框留空即打全部五端**。勾选任意组合时只打所选平台。首次试跑推荐切换到 `artifacts`，默认的 `prerelease` 会公开发布。

|模式|结果|
|---|---|
|artifacts|仅在 Actions 保留产物，不创建标签或 Release|
|prerelease|自动发布预览版 `v0.1.0-preview.<运行序号>`，不更改 Latest|
|draft|创建 `v0.1.0` 草稿并填好附件，留给维护者检查后手动发布|
|release|自动公开正式版 `v0.1.0`，标为 Latest。仅在选定平台和签名符合预期时使用|

例如仅验证 Linux 与 Windows，其他平台留空。

```sh
gh workflow run release.yml --ref main -f version=0.1.0 -f mode=artifacts -f linux=true -f windows=true
```

macOS 默认在两个原生 runner 上生成独立 DMG。Apple Silicon 首次使用 `macos-15`，在 Actions 重新运行失败任务时改用 `macos-26`。即使取消时还没有执行步骤，也可手动重试。两个镜像都使用 ARM64，托管队列容量仍由 GitHub 决定。只给 Apple Silicon 打包时，勾选 macOS 并设 `macos_arch=arm64`。Intel 选 `x64`，两者都要选 `both`。架构下拉框只过滤已选平台，单改下拉框且未勾选平台仍会打全部五端。

```sh
gh workflow run release.yml --ref main -f version=0.1.0 -f mode=artifacts -f macos=true -f macos_arch=arm64
gh workflow run release.yml --ref main -f version=0.1.0 -f mode=artifacts -f android=true -f android_apks=split
```

## macOS 拖拽安装

正式打包和手动验证共用 `.github/package-desktop.sh`。在原生 macOS 上需要 JDK 21 及 Python 3.11+。Gradle 生成应用，隔离环境中的 [dmgbuild](https://github.com/dmgbuild/dmgbuild) 写入 APFS 镜像及固定的 Finder 布局。保留 JDK 的双分辨率箭头背景，卷名包含版本、构建号和架构。使用应用自身图标，关闭 Finder 的内容预览。与 [create-dmg](https://github.com/create-dmg/create-dmg) 一样，右侧指向本机的 `/Applications`。

JDK 21 在 Intel 上可能生成未签名的应用。打包脚本会在临时副本上为未签名的应用补本地签名（ad hoc），保留已有签名。写入镜像前执行严格验签，已有签名损坏时停止打包。

工作流只读挂载最终 DMG，检查布局、图标资源、签名完整性、启动器和运行时架构，在隔离目录验证窗口与数据库。签名校验不代表 Apple 公证。安装时打开 DMG，把左侧 Momently 拖入右侧 Applications。每次涉及 Finder 显示的调整，还需要在目标系统检查挂载时的图标、实际拖放及首次启动。GitHub 的 macOS 15/26 运行器不能证明 macOS 27 的访达叠加图标已消失。

## 安装包与签名

|平台|每次选择生成的文件|安装前注意|
|---|---|---|
|Linux|x64 DEB|Debian 系发行版。包版本追加构建序号|
|Windows|x64 MSI|未签名，可能触发 SmartScreen|
|macOS|Intel 和 Apple Silicon 各一个 DMG，可单选|未公证。0.x 开发版的应用显示版本暂用 1.0.0，另设构建号|
|Android|默认提供四种 ABI 的已签名 Release APK 和一个签名 AAB|手机直接安装 APK。标记 `test-signed` 的附件使用单次构建密钥，换签前请先备份。|
|iOS|设备用 arm64 未签名 IPA|需自行使用合适的证书、配置文件及权限重新签名。不能直接安装或作为模拟器包|

Android 的 `android_apks=split` 为每个 ABI 生成可独立安装的完整 APK。多数新手机选 `arm64-v8a`，老款 32 位 ARM 设备选 `armeabi-v7a`，Intel 设备或模拟器按需选 `x86_64` 或 `x86`。可用 `adb shell getprop ro.product.cpu.abilist` 确认。想只保留一份直装包可选 `universal`。两种模式都只生成一个包含四种 ABI 的 AAB，由 Google Play 按设备分发。

### Android 签名与更新

- 受信任的默认分支自动使用四项 Actions Secrets。配置 `ANDROID_KEYSTORE_BASE64`（密钥库文件经 Base64 编码）、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。设置部分缺失、密码错误或校验失败会停止发布。正式分发请勾选 `sign_android` 强制使用固定证书。即使所有配置都缺失，这个选项也会阻止切换至临时证书。
- 默认分支没有配置任何密钥且未勾选强制选项时，工作流为本次运行生成临时自签证书。其他分支只允许临时签名。每次运行的全部 ABI 和 AAB 共用同一份证书，文件名包含 `test-signed`，临时私钥随签名步骤结束清除。测试 AAB 不用于商店分发。
- 同包名的覆盖安装要求签名一致且版本号不降低。临时证书跨构建变化，无法保证覆盖安装。更换证书前导出并核实备份，卸载会删除本机应用数据。要长期保留数据，请从第一次安装起就使用固定证书。版本号采用运行序号加一，同一次重跑保持不变。正式发布前核对已有渠道的最大版本号。
- 仅向编译前校验和签名步骤提供密钥。校验日志只显示证书 SHA-256 或出错的配置项。将密钥库与密码存放在仓库外并安全备份，禁止放进 Git、缓存、构建日志或附件。限制仓库写权限并保护发布分支，分支判断不能替代 GitHub 的机密访问控制。
- 发布前检查 APK 的应用 ID、版本号、架构、对齐、调试标记和签名，验证 AAB 的 JAR 签名。未签名中间文件留在构建目录中。

## 构建和体积验证

- 桌面打包按宿主 JDK 架构过滤 SQLite JDBC 与 JNA 的原生文件，保留类、许可和资源。转换可缓存，原始依赖和 JVM 测试类路径保持不变。若缺少目标库或依赖带签名，构建会停止。验证脚本检查 SQLite、JNA 和 Skiko 的实际文件，macOS 还用 `lipo` 检查启动器和 JVM。Windows、Linux 当前仅发布 x64。
- Android Release 同时启用 R8 代码和资源压缩。AGP 9.1.1 在生成 AAB 时[不接受多份压缩资源](https://issuetracker.google.com/issues/402800800)。脚本只编译一次通用 APK 和 AAB，再用 Info-ZIP 从未签名 APK 排除其他 ABI 的 `lib/` 文件。逐项比对文件名、大小、CRC 和压缩方式，核对 ELF 文件头和 ABI，按 16 KiB 对齐后签名并复验。四个 APK 共用一份映射表。Actions 在汇总时报告各文件 MiB，另存 `mapping.txt` 30 天供崩溃还原，发布附件不单列映射表。需要长期维护的版本请另行归档。手动运行 Verify Momently 时，还用调试密钥在临时模拟器检查压缩后的 x86_64 包。日常 Debug 和本地默认构建保留通用 APK。
- iOS 仅打包 arm64 真机，启用链接器死代码清理和 Swift `-Osize`，调试符号与 IPA 分离。验证任务按宿主架构缓存 Kotlin/Native 工具，Xcode 构建阶段负责链接共享框架。未启用实验性的 `smallBinary`。

本地 Linux 需安装 Info-ZIP 的 `zip` 和 `unzip`、Android Build Tools 36.0.0 以及构建 DEB 所需的 `fakeroot`。可使用相同版本号和构建号复测。切换模式前先保存上一轮产物。

```sh
export RELEASE_VERSION=0.1.0 RELEASE_BUILD=42
TARGET=linux-x64 bash .github/package-desktop.sh
ANDROID_APKS=split bash .github/package-android.sh build
ANDROID_APKS=split bash .github/package-android.sh sign-test
python3 -B -m unittest discover -s .github -p 'test_*.py'
```

### Windows MSI 压缩

解包核对文件后，从临时目录启动应用。在 90 秒内检查首次建库和窗口响应。Windows 上 PowerShell 单次探测受剩余时间限制，最多 15 秒，超时后继续检查。启动器提前退出、窗口持续无响应或数据库异常都会使任务失败。

Windows 发布使用 `:desktopApp:packageCompactMsi`。该任务从当前 Windows JDK 21 提取 [jpackage 的 WiX 模板](https://github.com/openjdk/jdk21u/blob/master/src/jdk.jpackage/windows/classes/jdk/jpackage/internal/resources/main.wxs)，为内嵌 CAB 设置 `CompressionLevel="high"`。沿用 Compose 的应用目录、图标、开始菜单和升级标识。此项优化只减少下载量，安装后仍保留全部文件。需要 WiX 3 的 `candle.exe` 与 `light.exe` 在 PATH 中。

在 Release Momently 勾选 Windows 并选择 `artifacts`，同一次编译会额外生成一份默认压缩的 MSI 作对照。摘要记录两份 MSI 的实际字节数，仅上传体积更小的高压缩包。发布流程会通过 `msiexec /a` 解包，核对应用文件的 SHA-256，并从解包目录启动应用检查窗口和空库。此项验证不覆盖用户机器上的安装、升级和卸载。

[Windows x64 同版构建记录](https://github.com/susanforme/Momently/actions/runs/52700078912/job/163097255678)使用提交 `476a207` 的同一份应用目录。默认 MSI 为 86,690,947 字节（82.67 MiB），高压缩 MSI 为 73,344,605 字节（69.95 MiB），按原始字节数计算减少 12.73 MiB（15.40%）。解包校验覆盖 249 个文件，按 JDK 规则校验 `app/.package` 中的应用名。可见窗口、空库初始化和 SQLite 完整性检查均通过。

### Linux 和 Android 同版对照

以 `1a7d27a` 的业务代码为基准，仅改变构建与打包配置。Linux x64、JDK 21、Gradle 9.3.1、版本 0.1.0、构建号 42。表中 Android 使用未签名 Release 文件，MiB 按 1,048,576 字节计算。

|产物|原大小|优化后|减少|
|---|---:|---:|---:|
|Linux x64 DEB|80.19 MiB|68.04 MiB|15.1%|
|Linux 应用目录文件总量|188.55 MiB|176.30 MiB|6.5%|
|Android 通用 APK|14.12 MiB|3.54 MiB|75.0%|
|Android 通用 APK 到 arm64-v8a 单包|14.12 MiB|3.49 MiB|75.3%|
|Android AAB|13.76 MiB|8.95 MiB|35.0%|

Android 通用 APK 中压缩后的 DEX 从 13.08 MiB 降到 2.90 MiB。单独拆分 arm64-v8a 只再节省约 48 KiB，四份直装包合计会占用更多分发空间。AAB 自带约 5.51 MiB 的压缩映射数据，Google Play 分发的设备 APK 不含这些元数据。

另用 AGP 的 ABI 拆包配置生成四个对照 APK。逐项比对，最终脚本输出的四个包与 AGP 同架构输出内容一致。两种 ARM 包逐字节相同，两个 x86 包各多 16 KiB 对齐填充。两种模式都验证了未签名构建、临时密钥签名、验签、附件清单和 SHA-256 汇总。测试密钥不用于发布。

Linux 的 SQLite JDBC 和 JNA 两个 JAR 合计减少约 12.26 MiB。优化前后均在隔离目录启动到可见窗口，空库初始化和 SQLite `quick_check` 通过。另对最终 DEB 解包并重复启动检查。其他桌面和 Apple 设备的包大小由各自 runner 实测。

最终 Android 构建用时 6 分 57 秒，包含一次 R8 压缩、Release APK、AAB 和通用 Debug APK。163 项任务中 138 项已是最新，2 项来自缓存。此结果不能用于推算冷构建提速。R8 增加了发布构建时间，普通推送只跑 Android Debug 验证。

## 下载、校验和失败恢复

各原生 runner 独立上传 `binary-*` 临时包，保留 7 天。选定目标全部成功后，汇总任务按矩阵逐一校验文件名、个数、大小和完整性，生成带版本号的总包及 `SHA256SUMS`，保留 14 天。下载总包解压后运行 `sha256sum -c SHA256SUMS`，在 macOS 使用 `shasum -a 256 -c SHA256SUMS`。Windows 可用 `Get-FileHash -Algorithm SHA256 <文件路径>` 比对。校验和只能检测内容不一致，不能证明发布者身份。

只有发布任务有仓库内容写权限。它不检出项目，先检查同名标签和已有发布，再创建指向构建提交的草稿，自动生成说明，逐件上传并比较 GitHub 报告的 SHA-256。全部一致才切换可见性。构建失败可重跑失败任务。上传失败如留下草稿，先检查其提交、附件及摘要，再决定手动补全或换版本重新发布。工作流不覆盖既有标签、草稿或公开附件。

## 设计依据

- GitHub 的[手动运行与分支选择](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow)、[工作流安全](https://docs.github.com/en/actions/reference/security/secure-use)、[产物传递](https://docs.github.com/en/actions/tutorials/store-and-share-data)及 [Release 附件接口](https://docs.github.com/en/rest/releases/assets)。第三方 Action 与官方 Action 都按完整提交固定。
- 参考 [LocalSend 的多平台构建与汇总](https://github.com/localsend/localsend/blob/12d127724828e194566d9b9848dc97d438b52be0/.github/workflows/release.yml)与 [Confetti 的 Android 发布实践](https://github.com/joreilly/Confetti/blob/be025d9d0c20c5b2c0bb419842a2e24a75a47a13/.github/workflows/publish-android.yml)。Momently 保留手动触发和无签名构建路径。
- [SQLite JDBC 按平台拆包的社区讨论](https://github.com/xerial/sqlite-jdbc/pull/1388)、[JNA 原生库加载](https://github.com/java-native-access/jna/blob/master/www/GettingStarted.md)与 [Compose 桌面分发配置](https://www.jetbrains.com/help/kotlin-multiplatform-dev/compose-native-distribution.html)。按操作系统选 SQLite 包仍可能包含多个 CPU 版本。
- [Android ABI 拆包](https://developer.android.com/build/configure-apk-splits)、[R8 与资源压缩](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization)及 [Kotlin/Native 二进制选项](https://kotlinlang.org/docs/native-binary-options.html)。
