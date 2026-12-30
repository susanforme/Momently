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

## 安装包与签名

|平台|每次选择生成的文件|安装前注意|
|---|---|---|
|Linux|x64 DEB|Debian 系发行版。包版本追加构建序号|
|Windows|x64 MSI|未签名，可能触发 SmartScreen|
|macOS|Intel 和 Apple Silicon 各一个 DMG|未公证。0.x 开发版的应用显示版本暂用 1.0.0，另设构建号|
|Android|默认提供未签名的 Release APK、AAB 和可安装的 Debug APK|AAB 供分发工具使用。不同运行的调试密钥可能不同，升级前先导出数据，避免卸载导致本机记录丢失|
|iOS|设备用 arm64 未签名 IPA|需自行使用合适的证书、配置文件及权限重新签名。不能直接安装或作为模拟器包|

Android 如需正式签名，在受信任的默认分支上启用 `sign_android`，并预先配置 Actions secrets `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。使用同一长期密钥，不要提交到 Git。启用后只输出签名 APK 和 AAB，缺密钥或校验失败则任务失败。使用运行序号加一作为 versionCode，同一次重跑保持不变。正式发版前核对已有渠道的最大版本号。限制仓库写权限并保护发布分支，工作流里的分支判断不能代替 GitHub 的机密访问控制。

## 下载、校验和失败恢复

各原生 runner 独立上传 `binary-*` 临时包，保留 7 天。选定目标全部成功后，汇总任务按矩阵逐一校验文件名、个数、大小和完整性，生成带版本号的总包及 `SHA256SUMS`，保留 14 天。下载总包解压后运行 `sha256sum -c SHA256SUMS`，在 macOS 使用 `shasum -a 256 -c SHA256SUMS`。Windows 可用 `Get-FileHash -Algorithm SHA256 <文件路径>` 比对。校验和只能检测内容不一致，不能证明发布者身份。

只有发布任务有仓库内容写权限。它不检出项目，先检查同名标签和已有发布，再创建指向构建提交的草稿，自动生成说明，逐件上传并比较 GitHub 报告的 SHA-256。全部一致才切换可见性。构建失败可重跑失败任务。上传失败如留下草稿，先检查其提交、附件及摘要，再决定手动补全或换版本重新发布。工作流不覆盖既有标签、草稿或公开附件。

## 设计依据

- GitHub 的[手动运行与分支选择](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow)、[工作流安全](https://docs.github.com/en/actions/reference/security/secure-use)、[产物传递](https://docs.github.com/en/actions/tutorials/store-and-share-data)及 [Release 附件接口](https://docs.github.com/en/rest/releases/assets)。第三方 Action 与官方 Action 都按完整提交固定。
- 参考 [LocalSend 的多平台构建与汇总](https://github.com/localsend/localsend/blob/12d127724828e194566d9b9848dc97d438b52be0/.github/workflows/release.yml)与 [Confetti 的 Android 发布实践](https://github.com/joreilly/Confetti/blob/be025d9d0c20c5b2c0bb419842a2e24a75a47a13/.github/workflows/publish-android.yml)。Momently 保留手动触发和无签名构建路径。
