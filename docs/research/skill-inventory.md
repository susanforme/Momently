# Skill 静态审核明细 · 2026-12-29 UTC

逐个读取 Git 跟踪的 SKILL.md，解析 YAML 并扫描全文。链接固定到默认分支抽查时的 HEAD。正文列取前两个二级标题，标签仅表示关键词出现，不能据此断言风险或兼容。含示例、测试夹具和嵌套文件，不等于 CLI 可安装数。格式初筛检查 name、description、名称格式和目录名，根入口豁免目录名。不执行上游脚本。

## 1. Kotlin/kotlin-agent-skills

[698af2dc51df8052a29284f14e6494805c23989d](https://github.com/Kotlin/kotlin-agent-skills/tree/698af2dc51df8052a29284f14e6494805c23989d) · 2026-12-08 · 11 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[skills/kotlin-backend-jpa-entity-mapping](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-backend-jpa-entity-mapping/SKILL.md)|kotlin-backend-jpa-entity-mapping ✓|Entity Design Rules / Identity and Equality||
|[skills/kotlin-native-swift-export-migration](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-native-swift-export-migration/SKILL.md)|kotlin-native-swift-export-migration ✓|Reference files — load as needed / Variables|Web, Android, Apple, 桌面, 架构, 命令|
|[skills/kotlin-tooling-agp9-migration](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-tooling-agp9-migration/SKILL.md)|kotlin-tooling-agp9-migration ✓|Step 0: Analyze the Project / Path A: Library Module Migration|Android, Apple, 桌面, 命令|
|[skills/kotlin-tooling-cocoapods-spm-migration](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-tooling-cocoapods-spm-migration/SKILL.md)|kotlin-tooling-cocoapods-spm-migration ✓|Requirements / Migration Overview|Apple, 命令|
|[skills/kotlin-tooling-gradle-to-kotlin-toolchain-plugin](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-tooling-gradle-to-kotlin-toolchain-plugin/SKILL.md)|kotlin-tooling-gradle-to-kotlin-toolchain-plugin ✓|Workflow / Concept mapping|桌面|
|[skills/kotlin-tooling-gradle-to-kotlin-toolchain-project](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-tooling-gradle-to-kotlin-toolchain-project/SKILL.md)|kotlin-tooling-gradle-to-kotlin-toolchain-project ✓|Principles / Workflow|Android, Apple, 桌面, 命令|
|[skills/kotlin-tooling-immutable-collections-0-5-x-migration](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-tooling-immutable-collections-0-5-x-migration/SKILL.md)|kotlin-tooling-immutable-collections-0-5-x-migration ✓|When it applies / Migration|命令|
|[skills/kotlin-tooling-java-to-kotlin](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-tooling-java-to-kotlin/SKILL.md)|kotlin-tooling-java-to-kotlin ✓|Workflow / Step 0: Scan & Detect Frameworks|Web, 桌面|
|[skills/kotlin-tooling-kotlin-toolchain-plugin-authoring](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-tooling-kotlin-toolchain-plugin-authoring/SKILL.md)|kotlin-tooling-kotlin-toolchain-plugin-authoring ✓|When to write a plugin / Layout|桌面|
|[skills/kotlin-tooling-kotlin-toolchain](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-tooling-kotlin-toolchain/SKILL.md)|kotlin-tooling-kotlin-toolchain ✓|Installation / CLI commands|Android, Apple, 桌面|
|[skills/kotlin-tooling-native-build-performance](https://github.com/Kotlin/kotlin-agent-skills/blob/698af2dc51df8052a29284f14e6494805c23989d/skills/kotlin-tooling-native-build-performance/SKILL.md)|kotlin-tooling-native-build-performance ✓|Step 0: Classify the Slow Scenario / Step 1: Audit and Measure|Web, Apple, 命令|

## 2. ronjunevaldoz/kmp-agent-skills

[0a04a9b571e349e22408ea9f864a26000dcb9a8b](https://github.com/ronjunevaldoz/kmp-agent-skills/tree/0a04a9b571e349e22408ea9f864a26000dcb9a8b) · 2026-12-02 · 80 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[skills/kmp-analytics](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-analytics/SKILL.md)|kmp-analytics ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 架构|
|[skills/kmp-android-cli](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-android-cli/SKILL.md)|kmp-android-cli ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 命令, 代理|
|[skills/kmp-api-mimicry](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-api-mimicry/SKILL.md)|kmp-api-mimicry ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构, 命令|
|[skills/kmp-audit](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-audit/SKILL.md)|kmp-audit ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 架构, 命令, 代理|
|[skills/kmp-benchmark](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-benchmark/SKILL.md)|kmp-benchmark ✓|When to Use This Skill / Recommendation First|桌面, 命令|
|[skills/kmp-biometric-auth](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-biometric-auth/SKILL.md)|kmp-biometric-auth ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 架构|
|[skills/kmp-ci-github-actions](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-ci-github-actions/SKILL.md)|kmp-ci-github-actions ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 命令|
|[skills/kmp-clean-architecture](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-clean-architecture/SKILL.md)|kmp-clean-architecture ✓|When to Use This Skill / Recommendation First|Web, Apple, 桌面, 架构, 命令|
|[skills/kmp-code-quality](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-code-quality/SKILL.md)|kmp-code-quality ✓|When to Use This Skill / Recommendation First|Web, Android, 命令|
|[skills/kmp-compose-accessibility](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-accessibility/SKILL.md)|kmp-compose-accessibility ✓|When to Use This Skill / Recommendation First|Web, Android, Apple|
|[skills/kmp-compose-adaptive-layout](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-adaptive-layout/SKILL.md)|kmp-compose-adaptive-layout ✓|When to Use This Skill / Compose Layout Fundamentals|Web, Android, Apple, 桌面, 架构|
|[skills/kmp-compose-animation](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-animation/SKILL.md)|kmp-compose-animation ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面|
|[skills/kmp-compose-design-system-extended](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-design-system-extended/SKILL.md)|kmp-compose-design-system-extended ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 命令|
|[skills/kmp-compose-design-system](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-design-system/SKILL.md)|kmp-compose-design-system ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 命令|
|[skills/kmp-compose-graphics-modifiers](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-graphics-modifiers/SKILL.md)|kmp-compose-graphics-modifiers ✓|When to Use This Skill / Recommendation First|架构|
|[skills/kmp-compose-preview-driven-development](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-preview-driven-development/SKILL.md)|kmp-compose-preview-driven-development ✓|When to Use This Skill / Recommendation First|Android, 桌面, 命令|
|[skills/kmp-compose-slot-api](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-slot-api/SKILL.md)|kmp-compose-slot-api ✓|When to Use This Skill / Recommendation First|架构|
|[skills/kmp-compose-state-container](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-state-container/SKILL.md)|kmp-compose-state-container ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 架构|
|[skills/kmp-compose-state-hoisting](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-state-hoisting/SKILL.md)|kmp-compose-state-hoisting ✓|When to Use This Skill / Recommendation First|Web, Android, 桌面, 架构|
|[skills/kmp-compose-web-performance](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-compose-web-performance/SKILL.md)|kmp-compose-web-performance ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 命令, 代理|
|[skills/kmp-coroutines-flow-patterns](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-coroutines-flow-patterns/SKILL.md)|kmp-coroutines-flow-patterns ✓|When to Use This Skill / Recommendation First|架构|
|[skills/kmp-crash-reporting](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-crash-reporting/SKILL.md)|kmp-crash-reporting ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 架构|
|[skills/kmp-datastore](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-datastore/SKILL.md)|kmp-datastore ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构|
|[skills/kmp-deep-linking](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-deep-linking/SKILL.md)|kmp-deep-linking ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构|
|[skills/kmp-delivery-lifecycle](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-delivery-lifecycle/SKILL.md)|kmp-delivery-lifecycle ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 架构, 命令|
|[skills/kmp-dependency-injection](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-dependency-injection/SKILL.md)|kmp-dependency-injection ✓|When to Use This Skill / Version Catalog Entries|Android, Apple, 桌面, 架构|
|[skills/kmp-desktop-app](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-desktop-app/SKILL.md)|kmp-desktop-app ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 命令|
|[skills/kmp-docs-site](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-docs-site/SKILL.md)|kmp-docs-site ✓|When to Use This Skill / Recommendation First|Web, 命令|
|[skills/kmp-expect-actual](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-expect-actual/SKILL.md)|kmp-expect-actual ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 架构, 命令|
|[skills/kmp-expert](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-expert/SKILL.md)|kmp-expert ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 架构, 命令, 代理|
|[skills/kmp-feature-flags](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-feature-flags/SKILL.md)|kmp-feature-flags ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 架构|
|[skills/kmp-feature-scaffold](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-feature-scaffold/SKILL.md)|kmp-feature-scaffold ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 架构, 命令|
|[skills/kmp-flavor-environment](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-flavor-environment/SKILL.md)|kmp-flavor-environment ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 命令|
|[skills/kmp-form-validation](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-form-validation/SKILL.md)|kmp-form-validation ✓|When to Use This Skill / Recommendation First|架构|
|[skills/kmp-github-issue-governance](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-github-issue-governance/SKILL.md)|kmp-github-issue-governance ✓|When to Use This Skill / Recommendation First|Web, Apple, 桌面, 命令, 代理|
|[skills/kmp-image-loading](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-image-loading/SKILL.md)|kmp-image-loading ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 架构|
|[skills/kmp-imagevector-generator](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-imagevector-generator/SKILL.md)|kmp-imagevector-generator ✓|Hard Rules (never violated) / When to Use This Skill|Web, 命令, 代理|
|[skills/kmp-in-app-purchases](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-in-app-purchases/SKILL.md)|kmp-in-app-purchases ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构|
|[skills/kmp-jni-pro](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-jni-pro/SKILL.md)|kmp-jni-pro ✓|References — Read Before Every Task / When to Use This Skill|Android, 桌面|
|[skills/kmp-kotlin-rpc](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-kotlin-rpc/SKILL.md)|kmp-kotlin-rpc ✓|Pre-implementation check (run before writing any `:data` layer code) / When to Use This Skill|Web, 桌面, 命令|
|[skills/kmp-kotlinpoet](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-kotlinpoet/SKILL.md)|kmp-kotlinpoet ✓|When to Use This Skill / Recommendation First|桌面, 架构|
|[skills/kmp-ktor-auth-service](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-ktor-auth-service/SKILL.md)|kmp-ktor-auth-service ✓|When to Use This Skill / Recommendation First|Web, 命令|
|[skills/kmp-ktor-realtime](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-ktor-realtime/SKILL.md)|kmp-ktor-realtime ✓|When to Use This Skill / Recommendation First|Web, 桌面|
|[skills/kmp-ktor-server](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-ktor-server/SKILL.md)|kmp-ktor-server ✓|When to Use This Skill / Recommendation First|Web, 桌面, 架构|
|[skills/kmp-layout-system](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-layout-system/SKILL.md)|kmp-layout-system ✓|Purpose / When to Use This Skill|Web, Android, Apple, 桌面, 命令, 代理|
|[skills/kmp-legal-docs](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-legal-docs/SKILL.md)|kmp-legal-docs ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 架构, 命令|
|[skills/kmp-lessons](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-lessons/SKILL.md)|kmp-lessons ✓|When to Use This Skill / Creating a Lesson — one file per finding|架构, 命令|
|[skills/kmp-library-publishing](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-library-publishing/SKILL.md)|kmp-library-publishing ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 架构, 命令|
|[skills/kmp-logging](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-logging/SKILL.md)|kmp-logging ✓|When to Use This Skill / Recommendation First|架构|
|[skills/kmp-mcp-sdk](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-mcp-sdk/SKILL.md)|kmp-mcp-sdk ✓|When to Use This Skill / Recommendation First|Apple, 桌面, 命令, 代理|
|[skills/kmp-migration](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-migration/SKILL.md)|kmp-migration ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构, 命令|
|[skills/kmp-mongodb-database](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-mongodb-database/SKILL.md)|kmp-mongodb-database ✓|When to Use This Skill / Recommendation First|Web, 桌面, 架构, 命令|
|[skills/kmp-mvi](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-mvi/SKILL.md)|kmp-mvi ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 架构|
|[skills/kmp-native-authoring](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-native-authoring/SKILL.md)|kmp-native-authoring ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 命令|
|[skills/kmp-navigation](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-navigation/SKILL.md)|kmp-navigation ✓|Overview / When to Use This Skill|Android, Apple, 桌面, 架构, 命令|
|[skills/kmp-network-layer](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-network-layer/SKILL.md)|kmp-network-layer ✓|Overview / When to Use This Skill|Android, Apple, 桌面, 架构, 命令|
|[skills/kmp-offline-first](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-offline-first/SKILL.md)|kmp-offline-first ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构|
|[skills/kmp-openrewrite](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-openrewrite/SKILL.md)|kmp-openrewrite ✓|When to Use This Skill / Recommendation First|Android, 命令|
|[skills/kmp-paging](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-paging/SKILL.md)|kmp-paging ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 架构|
|[skills/kmp-permissions](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-permissions/SKILL.md)|kmp-permissions ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构|
|[skills/kmp-presenter-module](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-presenter-module/SKILL.md)|kmp-presenter-module ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 架构|
|[skills/kmp-proguard-r8](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-proguard-r8/SKILL.md)|kmp-proguard-r8 ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构, 命令|
|[skills/kmp-project-docs-maintainer](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-project-docs-maintainer/SKILL.md)|kmp-project-docs-maintainer ✓|When to Use This Skill / Recommendation First|架构, 命令|
|[skills/kmp-push-notifications](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-push-notifications/SKILL.md)|kmp-push-notifications ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构|
|[skills/kmp-refactor](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-refactor/SKILL.md)|kmp-refactor ✓|When to Use This Skill / Recommendation First|Android, 架构, 命令|
|[skills/kmp-release](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-release/SKILL.md)|kmp-release ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面, 命令|
|[skills/kmp-repository-pattern](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-repository-pattern/SKILL.md)|kmp-repository-pattern ✓|When to Use This Skill / Recommendation First|Web, 架构|
|[skills/kmp-resilience](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-resilience/SKILL.md)|kmp-resilience ✓|When to Use This Skill / Recommendation First|桌面, 架构|
|[skills/kmp-roborazzi](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-roborazzi/SKILL.md)|kmp-roborazzi ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 架构, 命令|
|[skills/kmp-security](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-security/SKILL.md)|kmp-security ✓|When to Use This Skill / Recommendation First|Android, Apple, 桌面|
|[skills/kmp-shadcn-compose-layouts](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-shadcn-compose-layouts/SKILL.md)|kmp-shadcn-compose-layouts ✓|When to Use This Skill / Recommendation First|Web, 桌面, 命令|
|[skills/kmp-shadcn-compose](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-shadcn-compose/SKILL.md)|kmp-shadcn-compose ✓|When to Use This Skill / Component Keyword Matrix|Web, Android, Apple, 命令|
|[skills/kmp-shared-resources](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-shared-resources/SKILL.md)|kmp-shared-resources ✓|Overview / When to Use This Skill|Android, 桌面, 命令|
|[skills/kmp-skill-harvester](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-skill-harvester/SKILL.md)|kmp-skill-harvester ✓|When to Use This Skill / Recommendation First|架构, 命令|
|[skills/kmp-sqldelight-setup](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-sqldelight-setup/SKILL.md)|kmp-sqldelight-setup ✓|Overview / When to Use This Skill|Web, Android, Apple, 桌面, 架构, 命令|
|[skills/kmp-token-saver](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-token-saver/SKILL.md)|kmp-token-saver ✓|When to Use This Skill / Recommendation First|桌面, 命令, 代理|
|[skills/kmp-unit-testing](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-unit-testing/SKILL.md)|kmp-unit-testing ✓|When to Use This Skill / Recommendation First|Web, Android, Apple, 桌面, 命令|
|[skills/kmp-update](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-update/SKILL.md)|kmp-update ✓|When to Use This Skill / Recommendation First|命令, 代理|
|[skills/kmp-workmanager](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-workmanager/SKILL.md)|kmp-workmanager ✓|When to Use This Skill / Recommendation First|Android, Apple, 架构|
|[skills/kmp-xcframework-spm](https://github.com/ronjunevaldoz/kmp-agent-skills/blob/0a04a9b571e349e22408ea9f864a26000dcb9a8b/skills/kmp-xcframework-spm/SKILL.md)|kmp-xcframework-spm ✓|Overview / When to Use This Skill|Apple, 命令|

## 3. filippkowalski/kmp-skills-by-filip

[13211c14104ef03a25cbce0edd56f3b6ff21c2df](https://github.com/filippkowalski/kmp-skills-by-filip/tree/13211c14104ef03a25cbce0edd56f3b6ff21c2df) · 2026-09-30 · 22 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[skills/design-iterate](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/design-iterate/SKILL.md)|design-iterate ✓|Scope and capture / Focused changes|Android, Apple|
|[skills/kmp-agent-device-testing](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-agent-device-testing/SKILL.md)|kmp-agent-device-testing ✓|1. Android: a testTag is not a resource-id until an ancestor opts in / 2. Android: every sheet, dialog, m|Android, Apple, 命令|
|[skills/kmp-api-contracts](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-api-contracts/SKILL.md)|kmp-api-contracts ✓|1. An unknown enum value fails the whole decode / 2. A property without a default must be present, even w||
|[skills/kmp-app-architecture](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-app-architecture/SKILL.md)|kmp-app-architecture ✓|1. Composition can re-run its content lambda: build the object graph outside it / 2. Kotlin/Native cannot|Android, Apple|
|[skills/kmp-compose-motion](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-compose-motion/SKILL.md)|kmp-compose-motion ✓|Pairs with / Common motion advice in Compose terms|Web, Android, Apple|
|[skills/kmp-compose-upgrade](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-compose-upgrade/SKILL.md)|kmp-compose-upgrade ✓|1. If you use kotlinx-datetime: 0.7 moves `Clock` and `Instant` to `kotlin.time` / 2. If you move to AGP |Android, Apple, 桌面|
|[skills/kmp-compose-visuals](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-compose-visuals/SKILL.md)|kmp-compose-visuals ✓|1. Hold the Android splash until the first screen is ready, and release it from composition / 2. If you u|Android, Apple|
|[skills/kmp-ios-build](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-ios-build/SKILL.md)|kmp-ios-build ✓|1. If a Swift bridge forwards SDK data to Kotlin: a callback typed `Any` may carry a Swift value / 2. If |Android, Apple, 桌面|
|[skills/kmp-ktor-networking](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-ktor-networking/SKILL.md)|kmp-ktor-networking ✓|1. The OkHttp engine keeps a 10 s idle read timeout unless socketTimeoutMillis is set / 2. Ktor exception|Android, Apple, 桌面|
|[skills/kmp-revenuecat](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-revenuecat/SKILL.md)|kmp-revenuecat ✓|1. If you sell on both stores, one subscription has a different product id on each / 2. Buy the offering |Android, Apple|
|[skills/kmp-sheets-keyboard](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-sheets-keyboard/SKILL.md)|kmp-sheets-keyboard ✓|1. A ModalBottomSheet whose content is near its maximum height never settles / 2. Scrolling content in a |Android, Apple|
|[skills/kmp-store-release](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-store-release/SKILL.md)|kmp-store-release ✓|1. A debug `applicationIdSuffix` hides Play Billing products and breaks static shortcuts / 2. A blank rel|Android, Apple|
|[skills/kmp-streaming-audio](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-streaming-audio/SKILL.md)|kmp-streaming-audio ✓|1. AudioTrack.stop() resets the playhead, so wait for playout before you stop / 2. play() on a stopped AV|Android, Apple|
|[skills/kmp-strings-localization](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-strings-localization/SKILL.md)|kmp-strings-localization ✓|1. `getString` on the main dispatcher can deadlock with `stringResource` / 2. If you send loc-key pushes |Android, Apple, 桌面|
|[skills/kmp-testing-strategy](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/skills/kmp-testing-strategy/SKILL.md)|kmp-testing-strategy ✓|1. One target's green run says nothing about the other / 2. Kotlin/Native rejects a comma in a backticked|Android, Apple, 桌面, 命令|
|[third-party/emilkowalski-skills/skills/animate](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/third-party/emilkowalski-skills/skills/animate/SKILL.md)|animate ✓|Initial Response / Operating Posture|Web, Apple|
|[third-party/emilkowalski-skills/skills/animation-vocabulary](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/third-party/emilkowalski-skills/skills/animation-vocabulary/SKILL.md)|animation-vocabulary ✓|Initial Response / Quick Start|Web, Apple|
|[third-party/emilkowalski-skills/skills/apple-design](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/third-party/emilkowalski-skills/skills/apple-design/SKILL.md)|apple-design ✓|Initial Response / The Core Idea|Web, Apple, 桌面|
|[third-party/emilkowalski-skills/skills/emil-design-eng](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/third-party/emilkowalski-skills/skills/emil-design-eng/SKILL.md)|emil-design-eng ✓|Initial Response / Core Philosophy|Web, Apple, 命令|
|[third-party/emilkowalski-skills/skills/find-animation-opportunities](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/third-party/emilkowalski-skills/skills/find-animation-opportunities/SKILL.md)|find-animation-opportunities ✓|Initial Response / Operating Posture|Web|
|[third-party/emilkowalski-skills/skills/improve-animations](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/third-party/emilkowalski-skills/skills/improve-animations/SKILL.md)|improve-animations ✓|Initial Response / Operating Posture|Web, 代理|
|[third-party/emilkowalski-skills/skills/review-animations](https://github.com/filippkowalski/kmp-skills-by-filip/blob/13211c14104ef03a25cbce0edd56f3b6ff21c2df/third-party/emilkowalski-skills/skills/review-animations/SKILL.md)|review-animations ✓|Initial Response / Operating Posture|Web|

## 4. Meet-Miyani/compose-skill

[5841d1e146d205e7fc6ab22bf297cb1b7f4b4c5b](https://github.com/Meet-Miyani/compose-skill/tree/5841d1e146d205e7fc6ab22bf297cb1b7f4b4c5b) · 2026-11-08 · 7 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[skills/compose-architecture](https://github.com/Meet-Miyani/compose-skill/blob/5841d1e146d205e7fc6ab22bf297cb1b7f4b4c5b/skills/compose-architecture/SKILL.md)|compose-architecture ✓|Operating stance / When NOT to use|Android, Apple, 桌面, 架构, 命令|
|[skills/compose-data](https://github.com/Meet-Miyani/compose-skill/blob/5841d1e146d205e7fc6ab22bf297cb1b7f4b4c5b/skills/compose-data/SKILL.md)|compose-data ✓|Operating stance / When NOT to use|Android, Apple, 桌面, 架构, 命令|
|[skills/compose-feature](https://github.com/Meet-Miyani/compose-skill/blob/5841d1e146d205e7fc6ab22bf297cb1b7f4b4c5b/skills/compose-feature/SKILL.md)|compose-feature ✓|Operating stance / When NOT to use|Android, Apple, 桌面, 架构, 命令|
|[skills/compose-platform](https://github.com/Meet-Miyani/compose-skill/blob/5841d1e146d205e7fc6ab22bf297cb1b7f4b4c5b/skills/compose-platform/SKILL.md)|compose-platform ✓|Operating stance / When NOT to use|Android, Apple, 桌面, 架构, 命令|
|[skills/compose-project](https://github.com/Meet-Miyani/compose-skill/blob/5841d1e146d205e7fc6ab22bf297cb1b7f4b4c5b/skills/compose-project/SKILL.md)|compose-project ✓|Operating stance / When NOT to use|Android, Apple, 桌面, 架构, 命令, 代理|
|[skills/compose-ui](https://github.com/Meet-Miyani/compose-skill/blob/5841d1e146d205e7fc6ab22bf297cb1b7f4b4c5b/skills/compose-ui/SKILL.md)|compose-ui ✓|Operating stance / When NOT to use|Android, Apple, 桌面, 架构|
|[skills/compose](https://github.com/Meet-Miyani/compose-skill/blob/5841d1e146d205e7fc6ab22bf297cb1b7f4b4c5b/skills/compose/SKILL.md)|compose ✓|Every task / Question 0: Is the task clear enough to act?|Apple, 桌面|

## 5. aldefy/compose-skill

[6e838c050468b8e4c1988f121033775326d38f20](https://github.com/aldefy/compose-skill/tree/6e838c050468b8e4c1988f121033775326d38f20) · 2026-11-07 · 1 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[skills/compose-expert](https://github.com/aldefy/compose-skill/blob/6e838c050468b8e4c1988f121033775326d38f20/skills/compose-expert/SKILL.md)|compose-expert ✓|When this skill applies / Quick Routing|Android, Apple, 桌面, 架构|

## 6. naufalprakoso/Compose-Circuit-Skills

[f997b4cdaa1ee7460be52806aa102ed1da8321ca](https://github.com/naufalprakoso/Compose-Circuit-Skills/tree/f997b4cdaa1ee7460be52806aa102ed1da8321ca) · 2026-08-12 · 1 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[根](https://github.com/naufalprakoso/Compose-Circuit-Skills/blob/f997b4cdaa1ee7460be52806aa102ed1da8321ca/SKILL.md)|compose-circuit-skills ✓|Overview / Source Priority|Android, 架构|

## 7. gabros20/design-skill

[1567f1c0148eaec2a1332c2bdb6d41439aad9d3d](https://github.com/gabros20/design-skill/tree/1567f1c0148eaec2a1332c2bdb6d41439aad9d3d) · 2026-11-22 · 1 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[skills/design](https://github.com/gabros20/design-skill/blob/1567f1c0148eaec2a1332c2bdb6d41439aad9d3d/skills/design/SKILL.md)|design ✓|Mission and boundary / Standalone context check|Android, Apple|

## 8. mae616/design-skills

[79e3398bee27664de70c7b97a30dd928f6fe7976](https://github.com/mae616/design-skills/tree/79e3398bee27664de70c7b97a30dd928f6fe7976) · 2026-01-30 · 5 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[skills/accessibility-engineer](https://github.com/mae616/design-skills/blob/79e3398bee27664de70c7b97a30dd928f6fe7976/skills/accessibility-engineer/SKILL.md)|accessibility-engineer ✓|When to Apply / Core Principles (Most Important)|Web|
|[skills/creative-coder](https://github.com/mae616/design-skills/blob/79e3398bee27664de70c7b97a30dd928f6fe7976/skills/creative-coder/SKILL.md)|creative-coder ✓|When to Apply / Core Principles||
|[skills/frontend-implementation](https://github.com/mae616/design-skills/blob/79e3398bee27664de70c7b97a30dd928f6fe7976/skills/frontend-implementation/SKILL.md)|frontend-implementation ✓|When to Apply / Core Principles|Apple|
|[skills/ui-designer](https://github.com/mae616/design-skills/blob/79e3398bee27664de70c7b97a30dd928f6fe7976/skills/ui-designer/SKILL.md)|ui-designer ✓|When to Apply / Core Principles||
|[skills/usability-psychologist](https://github.com/mae616/design-skills/blob/79e3398bee27664de70c7b97a30dd928f6fe7976/skills/usability-psychologist/SKILL.md)|usability-psychologist ✓|When to Apply / Core Principles||

## 9. knja/ui-agent-skills

[18aa2d33fb9952c543894d84bcb4f6b846375db2](https://github.com/knja/ui-agent-skills/tree/18aa2d33fb9952c543894d84bcb4f6b846375db2) · 2026-12-11 · 5 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[skills/accessibility](https://github.com/knja/ui-agent-skills/blob/18aa2d33fb9952c543894d84bcb4f6b846375db2/skills/accessibility/SKILL.md)|accessibility ✓|1. Determine scope and authority / 2. Work according to the requested mode|Web, 桌面|
|[skills/design-system](https://github.com/knja/ui-agent-skills/blob/18aa2d33fb9952c543894d84bcb4f6b846375db2/skills/design-system/SKILL.md)|design-system ✓|Inventory first / Design|Web|
|[skills/frontend-design](https://github.com/knja/ui-agent-skills/blob/18aa2d33fb9952c543894d84bcb4f6b846375db2/skills/frontend-design/SKILL.md)|frontend-design ✓|Discover / Design and implement||
|[skills/ui-review](https://github.com/knja/ui-agent-skills/blob/18aa2d33fb9952c543894d84bcb4f6b846375db2/skills/ui-review/SKILL.md)|ui-review ✓|Establish scope / Inspect||
|[skills/ux-writing](https://github.com/knja/ui-agent-skills/blob/18aa2d33fb9952c543894d84bcb4f6b846375db2/skills/ux-writing/SKILL.md)|ux-writing ✓|||

## 10. RubenGlez/mobile-design

[fac8ab400594e278c1580e8e8e8c7deece1f161a](https://github.com/RubenGlez/mobile-design/tree/fac8ab400594e278c1580e8e8e8c7deece1f161a) · 2026-12-16 · 1 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[根](https://github.com/RubenGlez/mobile-design/blob/fac8ab400594e278c1580e8e8e8c7deece1f161a/SKILL.md)|mobile-design ✓|Modes / Operating Loop (Design mode)|Android, Apple, 桌面|

## 11. mblode/agent-skills

[09d35021026cae7542b17d4df529a1a0b4ec3546](https://github.com/mblode/agent-skills/tree/09d35021026cae7542b17d4df529a1a0b4ec3546) · 2026-12-29 · 63 份

|入口路径（省略 SKILL.md）|名称与初筛|正文节选索引|全文信号|
|---|---|---|---|
|[skills/agent-ready-repo](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-ready-repo/SKILL.md)|agent-ready-repo ✓|Files / Modes||
|[skills/agent-ready-site](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-ready-site/SKILL.md)|agent-ready-site ✓|Contents / Workflow|Web, 命令|
|[skills/agent-skills-creator](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/SKILL.md)|agent-skills-creator ✓|Choose a Mode / Reference Files|Apple, 命令, 代理|
|[skills/agent-skills-creator/evals/fixtures/checkout-screenshot-skill/base/skills/pr-summary](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/checkout-screenshot-skill/base/skills/pr-summary/SKILL.md)|pr-summary ✓|Steps / Gotchas||
|[skills/agent-skills-creator/evals/fixtures/checkout-screenshot-skill/base/skills/social-card](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/checkout-screenshot-skill/base/skills/social-card/SKILL.md)|social-card ✓|Before you start / Steps||
|[skills/agent-skills-creator/evals/fixtures/claude-only-frontmatter/base/skills/changelog-draft](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/claude-only-frontmatter/base/skills/changelog-draft/SKILL.md)|changelog-draft ✓|Steps / Gotchas|命令|
|[skills/agent-skills-creator/evals/fixtures/claude-only-frontmatter/base/skills/ticket-reply](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/claude-only-frontmatter/base/skills/ticket-reply/SKILL.md)|ticket-reply ✓|Steps / Gotchas||
|[skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/access-control](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/access-control/SKILL.md)|access-control ✓|Rules||
|[skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/api-endpoints](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/api-endpoints/SKILL.md)|api-endpoints ✓|Rules|命令|
|[skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/background-jobs](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/background-jobs/SKILL.md)|background-jobs ✓|Rules|命令|
|[skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/billing](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/billing/SKILL.md)|billing ✓|Rules||
|[skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/database](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/database/SKILL.md)|database ✓|Rules|命令|
|[skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/forecast-models](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/forecast-models/SKILL.md)|forecast-models ✓|Rules||
|[skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/frontend-components](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/frontend-components/SKILL.md)|frontend-components ✓|Rules|Web|
|[skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/observability](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/observability/SKILL.md)|observability ✓|Rules||
|[skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/prompt-tuning](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/crowded-skill-listing/base/.agents/skills/prompt-tuning/SKILL.md)|prompt-tuning ✓|Rules|命令|
|[skills/agent-skills-creator/evals/fixtures/duplicated-tells-list/base/skills/blog-drafts](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/duplicated-tells-list/base/skills/blog-drafts/SKILL.md)|blog-drafts ✓|Steps / Tells to remove||
|[skills/agent-skills-creator/evals/fixtures/duplicated-tells-list/base/skills/incident-comms](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/duplicated-tells-list/base/skills/incident-comms/SKILL.md)|incident-comms ✓|Steps / Rules||
|[skills/agent-skills-creator/evals/fixtures/duplicated-tells-list/base/skills/release-notes](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/duplicated-tells-list/base/skills/release-notes/SKILL.md)|release-notes ✓|Steps / Writing well|命令|
|[skills/agent-skills-creator/evals/fixtures/duplicated-tells-list/base/skills/support-replies](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/duplicated-tells-list/base/skills/support-replies/SKILL.md)|support-replies ✓|Steps / Tells to remove||
|[skills/agent-skills-creator/evals/fixtures/frontier-model-refresh/base/skills/api-pagination](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/frontier-model-refresh/base/skills/api-pagination/SKILL.md)|api-pagination ✓|Contract / Steps||
|[skills/agent-skills-creator/evals/fixtures/frontier-model-refresh/base/skills/release-tagging](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/frontier-model-refresh/base/skills/release-tagging/SKILL.md)|release-tagging ✓|Version rules / Steps|命令|
|[skills/agent-skills-creator/evals/fixtures/frontier-model-refresh/base/skills/secret-rotation](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/frontier-model-refresh/base/skills/secret-rotation/SKILL.md)|secret-rotation ✓|Steps / Rules|命令|
|[skills/agent-skills-creator/evals/fixtures/frontier-model-refresh/base/skills/tidy-comments](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/frontier-model-refresh/base/skills/tidy-comments/SKILL.md)|tidy-comments ✓|Principles / Steps||
|[skills/agent-skills-creator/evals/fixtures/long-deploy-checklist/base/skills/deploy-checklist](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/long-deploy-checklist/base/skills/deploy-checklist/SKILL.md)|deploy-checklist ✓|Why deployment discipline matters / What a deployment is|Web|
|[skills/agent-skills-creator/evals/fixtures/long-deploy-checklist/base/skills/incident-notes](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/long-deploy-checklist/base/skills/incident-notes/SKILL.md)|incident-notes ✓|Steps / Gotchas||
|[skills/agent-skills-creator/evals/fixtures/stops-for-review/base/skills/bug-report](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/stops-for-review/base/skills/bug-report/SKILL.md)|bug-report ✓|Steps / Gotchas||
|[skills/agent-skills-creator/evals/fixtures/stops-for-review/base/skills/feature-implementation](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agent-skills-creator/evals/fixtures/stops-for-review/base/skills/feature-implementation/SKILL.md)|feature-implementation ✓|Steps / Gotchas|命令|
|[skills/agents-md](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agents-md/SKILL.md)|agents-md ✓|Choose a Mode / Size Budget|Apple, 命令, 代理|
|[skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/add-api-route](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/add-api-route/SKILL.md)|add-api-route ✓|Gotchas||
|[skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/db-migrations](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/db-migrations/SKILL.md)|db-migrations ✓|Gotchas|命令|
|[skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/email-template](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/email-template/SKILL.md)|email-template ✓|Gotchas|命令|
|[skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/refund-rules](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/refund-rules/SKILL.md)|refund-rules ✓|Changing a rule||
|[skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/release-checklist](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/release-checklist/SKILL.md)|release-checklist ✓|||
|[skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/seed-data](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agents-md/evals/fixtures/instruction-creep/base/.claude/skills/seed-data/SKILL.md)|seed-data ✓||命令|
|[skills/agents-md/evals/fixtures/shared-triage-skill/base/skills/release-notes](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agents-md/evals/fixtures/shared-triage-skill/base/skills/release-notes/SKILL.md)|release-notes ✓|Steps / Gotchas|命令|
|[skills/agents-md/evals/fixtures/shared-triage-skill/base/skills/triage-errors](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/agents-md/evals/fixtures/shared-triage-skill/base/skills/triage-errors/SKILL.md)|triage-errors ✓|Steps / Gotchas|命令|
|[skills/app-verification](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/app-verification/SKILL.md)|app-verification ✓|Invocation / Contents|Apple, 桌面|
|[skills/autoship](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/autoship/SKILL.md)|autoship ✓|The Release Loop / Reference Files|命令|
|[skills/ax-audit](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/ax-audit/SKILL.md)|ax-audit ✓|Contents / Audit workflow|Apple|
|[skills/chat-history](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/chat-history/SKILL.md)|chat-history ✓|Workflow / Execute the primitives|Apple, 命令, 代理|
|[skills/ci-speedup](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/ci-speedup/SKILL.md)|ci-speedup ✓|The Model / Reference Files|Apple, 命令, 代理|
|[skills/codebase-architecture](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/codebase-architecture/SKILL.md)|codebase-architecture ✓|Contents / Modes|Apple, 命令|
|[skills/dx-audit](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/dx-audit/SKILL.md)|dx-audit ✓|Modes / Audit progress|Apple, 命令|
|[skills/eli5](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/eli5/SKILL.md)|eli5 ✓|Pick the form / Boundaries|Web, Apple|
|[skills/ghostwriter](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/ghostwriter/SKILL.md)|ghostwriter ✓|Choose the job / Load the voice|Web, Apple, 命令|
|[skills/multi-tenant-architecture](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/multi-tenant-architecture/SKILL.md)|multi-tenant-architecture ✓|Contents / Platform dispatch (decide first)|Apple, 命令|
|[skills/narrative](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/narrative/SKILL.md)|narrative ✓|Run two diamonds / Grill me mode||
|[skills/planning](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/planning/SKILL.md)|planning ✓|References / Workflow|Apple|
|[skills/pr-babysitter](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/pr-babysitter/SKILL.md)|pr-babysitter ✓|Mode Selection / Reference Files|命令, 代理|
|[skills/pr-creator](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/pr-creator/SKILL.md)|pr-creator ✓|Reference Files / Workflow|Apple, 命令, 代理|
|[skills/presentation-creator](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/presentation-creator/SKILL.md)|presentation-creator ✓|Workflow / Gotchas|Web, Apple|
|[skills/product-design](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/product-design/SKILL.md)|product-design ✓|Routing boundary / Request modes|Web|
|[skills/save-md](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/save-md/SKILL.md)|save-md ✓|Done / Gotchas|Web, Apple, 命令|
|[skills/scaffold-cli](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/scaffold-cli/SKILL.md)|scaffold-cli ✓|Reference Files / Scaffold Workflow|Apple, 命令|
|[skills/scaffold-nextjs](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/scaffold-nextjs/SKILL.md)|scaffold-nextjs ✓|Reference Files / Scaffold Workflow|Web, Apple, 命令|
|[skills/seo](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/seo/SKILL.md)|seo ✓|Route the task / Establish the evidence boundary|Web, Apple|
|[skills/test-audit](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/test-audit/SKILL.md)|test-audit ✓|Pick a mode / Set a target before starting|Apple|
|[skills/tidy](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/tidy/SKILL.md)|tidy ✓|Report or apply / Harness precedence|Apple, 命令, 代理|
|[skills/typography-audit](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/typography-audit/SKILL.md)|typography-audit ✓|Audit Workflow / Scoping Signals → Categories|Web, Apple|
|[skills/ui-animation](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/ui-animation/SKILL.md)|ui-animation ✓|Reference files / Core rules|Web, Apple, 命令|
|[skills/ui-design](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/ui-design/SKILL.md)|ui-design ✓|Existing brand and specs / Modes|Web, Apple, 桌面|
|[skills/ui-verification](https://github.com/mblode/agent-skills/blob/09d35021026cae7542b17d4df529a1a0b4ec3546/skills/ui-verification/SKILL.md)|ui-verification ✓|Contents / When to run|Web, Apple|
