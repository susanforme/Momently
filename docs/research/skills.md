# 01 · 项目 Skill 候选审核

[回到规划](../PLAN.md) · 2026-12-29 UTC · **已安装 5 个，Codex 识别 5 个**

## 范围和证据

在仓库外浅克隆 11 个默认分支，按 Git 跟踪路径读取全部 197 份 SKILL.md，检查 YAML、正文结构及关键词，重点阅读入围和有冲突的入口。再用 npm 解析到的 skills 1.13.0 查 --help 并对各本地副本运行 add --list。合计发现 157 个入口。其余 40 份包括第三方合集和评测夹具。[逐文件索引](skill-inventory.md) 给出固定提交、原文、正文标题和格式检查。日期是默认分支最后提交日期，仅说明有更新，不能证明每个 Skill 仍在维护。没有对全部附带代码逐行审计或运行。未把检查到的指令当成本项目规则。

|仓库|提交日期与短 SHA|文件 / CLI|正文判断与取舍|
|---|---|---:|---|
|Kotlin/kotlin-agent-skills|12-08 698af2d|11 / 11|选 kotlin-tooling-native-build-performance。按冷暖、编译或链接、debug 或分发采样。附 shell 检查脚本，执行前复核。其余多是 Swift Export、AGP、工具链迁移，没有通用 KMP 规范全集。|
|ronjunevaldoz/kmp-agent-skills|12-02 0a04a9b|80 / 80|只选 kmp-compose-state-hoisting，区分组件状态与屏幕状态。kmp-sqldelight-setup 预设 kmp-feature-scaffold、:core:database、Koin 和 Web 验证任务，与本计划不符。选 SQLDelight 也无需装此入口。|
|filippkowalski/kmp-skills-by-filip|09-30 13211c1|22 / 15|选 kmp-testing-strategy，覆盖 Native 测试名、资源上下文、虚拟时间与零测试风险。示例偏双移动端，不能照搬 Gradle 任务名或要求所有平台用例总数相同。iOS 构建与国际化条目按需再评，排除 third-party。|
|Meet-Miyani/compose-skill|11-08 5841d1e|7 / 7|compose-ui 要求先经路由 Skill，强制 Route、ViewModel 和配套验证，与轻量状态管理边界重叠。暂缓整套。|
|aldefy/compose-skill|11-07 6e838c0|1 / 1|compose-expert 覆盖多平台、重组和互操作，触发范围含 PR、TV、Web。正文有转插件分发提示，先核对更新路径，避免重复。|
|naufalprakoso/Compose-Circuit-Skills|08-12 f997b4c|1 / 1|从项目版本探测到 Circuit Presenter 与导航，留到采用 Circuit 后。|
|gabros20/design-skill|11-22 1567f1c|1 / 1|有 iOS、Android 和原型分流，视觉方向和交互覆盖较宽，与下两项设计选择重叠。|
|mae616/design-skills|01-30 79e3398|5 / 5|认知负荷与防错可参考，前端实现、创意编码和网页无障碍规则不能直接当 Compose 验收。较久未更新。|
|knja/ui-agent-skills|12-11 18aa2d3|5 / 5|ui-review 要求实际证据、按影响分级，值得保留到首个可运行页面。现阶段没有 UI 供审查。|
|RubenGlez/mobile-design|12-16 fac8ab4|1 / 1|选 mobile-design，覆盖手势、窄屏、触摸区域、恢复与本地化。只用于移动端适配。|
|mblode/agent-skills|12-29 09d3502|63 / 30|选 product-design，明确作用对象、可逆性、异常与恢复。保留 references/rules.md 等依赖。提到的 ui-design、ghostwriter 不随之安装，忽略 evals 内嵌示例。|

## 首批五个已安装，职责分开

|实际目录（相对项目根）|使用时机|
|---|---|
|.agents/skills/product-design/|先确定流程、误操作及恢复语义|
|.agents/skills/mobile-design/|再适配 iOS 和 Android，不改业务语义|
|.agents/skills/kmp-compose-state-hoisting/|实现时决定状态归属，不强制引入 ViewModel|
|.agents/skills/kmp-testing-strategy/|设计和核实共享测试，另补桌面矩阵|
|.agents/skills/kotlin-tooling-native-build-performance/|按需诊断 iOS 编译与链接，不能用于断言运行速度|

[Codex 官方发现规则](https://developers.openai.com/codex/skills/) 支持从当前目录向上到仓库根的 .agents/skills。应从 Momently 根或子目录启动。

## 安装与验收记录

- 使用已审查的固定提交导出 Skill 内容，再运行 skills 1.13.0 add，参数为 `--project --agent codex --skill <名称> --copy --yes --no-telemetry --no-lockfile`。项目直接跟踪文件，无需全局安装。为避免将临时来源写入 CLI 锁文件，使用[仓库、提交、许可证及逐文件 SHA-256 清单](skill-sources.json)固定版本。CLI 显示 untracked 表示未由其锁文件跟踪，Git 跟踪另行验证。
- 五个目录共 49 个文件，含原始 SKILL.md、所有 references、附带脚本、评测和各自的根许可证。mobile-design 位于上游仓库根，只取入口、references、evals 和 LICENSE，未导入上游仓库的协作规则和 CI 文件。逐文件与对应提交比对，内容一致。无符号链接。未执行构建诊断脚本。
- `npx --yes skills@1.13.0 list --agent codex --json` 返回五个项目入口。独立启动 Codex CLI 0.172.0-alpha.2 的 app-server，隔离用户配置，分别用项目根目录和 docs 子目录发起 `skills/list` 并强制刷新。五个名称均唯一，scope 为 repo、enabled 为 true，路径与上表对应，errors 为空。
- 本次设计使用 product-design、mobile-design。另三个工程 Skill 只验证发现与内容完整性，未执行工程任务。此检查不保证任意自然语言提示都会自动触发它们。
- 复用时从仓库根启动 Codex，可显式指定 `$product-design` 等名称。升级前重新审查上游差异、许可证和脚本，按新版本重做校验。不要自动用分支最新内容覆盖。
