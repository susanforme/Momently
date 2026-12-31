# 03 · 五平台技术选型与验证边界

[回到规划](../PLAN.md) · 2026-12-29 UTC。版本是本轮官方发布页或制品快照，不能当作已验证可一起构建的版本清单。KMP 库按 Android、iOS、桌面 JVM 三种消费路径核实，三套桌面 OS 的安装包、原生依赖和系统集成还须分别验收。

## 平台事实

[KMP 和 CMP 稳定性表](https://kotlinlang.org/docs/multiplatform/supported-platforms.html) 将 Android、iOS、Desktop JVM 的 Compose 支持列为 Stable。[CMP 1.13.0 兼容表](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html)给出下列边界，应用最低要求还要取依赖、工具链和分发条件交集。**本轮无应用构建或运行结果。**

|平台|框架文档范围|实际检查要求与发布形态|
|---|---|---|
|macOS|13 起，arm64|Mac 上构建 dmg/pkg、签名公证。验证菜单栏、Cmd、文件权限、Keychain、VoiceOver。Intel Mac 未列入此版本矩阵。|
|Windows|10 起，x86-64、arm64|同系统打 msi/exe，签名，验证高 DPI、中文输入、Ctrl、安装目录只读、DPAPI、原生库解包。|
|Linux|列出 Ubuntu 20.04 起，x86-64、arm64|先 Ubuntu x64 deb，另评 rpm。Wayland/X11、字体、文件选择、Secret Service 缺失情形与辅助技术实测。|
|Android|API 21 起，框架页另注明仅 64 位|候选实际下限 API 26，待设备分布和依赖确认。模拟器和物理机测返回、进程回收、TalkBack、文档提供者。APK 测试，签名 AAB 分发。|
|iOS|14 起|Mac + Xcode，iosArm64 真机与 iosSimulatorArm64。验证 Swift 宿主、键盘安全区、返回中断、后台和沙盒文件。归档签名后用 TestFlight。|

[桌面分发](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html)使用 JVM、jlink 和 jpackage，按宿主 OS 打包，至少 JDK 17；建议开发用 JDK 21。安装包携带运行时，不要求用户自装 JDK。暂不增加三组 Kotlin/Native 桌面 UI 目标。iOS 先直接集成当前架构的 framework，只有独立分发需要才做 XCFramework。

## 候选对照

以下维护信号来自各仓库 GitHub releases/latest、Google 发布记录或官方示例。括号内为 2026 年月日。表中“全”表示覆盖三条消费路径，不表示每个扩展、系统能力或架构已验证。

|能力与来源|支持与维护信号|取舍与长期建议|
|---|---|---|
|[Kotlin](https://github.com/JetBrains/kotlin/releases) + [CMP](https://github.com/JetBrains/compose-multiplatform/releases)|全，2.5.0 (12-02)、1.13.0 (12-01)|核心成熟。Compose Compiler 插件与 Kotlin 同版。按兼容表一起锁定 Gradle、AGP、Xcode、JDK，再做更新矩阵。|
|[Material 3 发布变体](https://repo.maven.apache.org/maven2/org/jetbrains/compose/material3/material3/1.13.0/material3-1.13.0.module)|1.13.0 有 Android、desktop、iOS 真机和模拟器制品|通用控件基础可用。自适应库、实验组件另核，动态色、窗口装饰、右键、日期输入、弹层焦点和系统返回不得假设一致。|
|[SQLDelight](https://github.com/sqldelight/sqldelight/releases/tag/2.4.1)|全，2.4.1 (10-06)，成熟 SQL 代码生成|已确定。审查复杂 SQL 和迁移方便，开发者承担关系映射、驱动选择和 SQL 方言兼容。|
|[Room KMP](https://developer.android.com/kotlin/multiplatform/room) 和 [发布记录](https://developer.android.com/jetpack/androidx/releases/room)|全，2.8.5 (09-09)。Android 历史较长，共享 API 有缺口|DAO、实体、BundledSQLiteDriver 有利于一致性。各目标 KSP 增加构建配置，部分 Android API 无公共等价。若统一引擎比显式 SQL 重要，纳入同题对照。直接 SQLite 控制强，但手写映射和迁移检查负担大。|
|手动构造 / [Koin](https://insert-koin.io/docs/reference/koin-mp/kmp/)|全，Koin 4.2.2 (06-15)|先用构造器和宿主装配，可见且易替换。对象作用域复杂后评估 Koin，运行时 DSL 需测缺失绑定，先不加编译插件。|
|[Navigation 3](https://kotlinlang.org/docs/multiplatform/compose-navigation-3.html)|全，CMP 1.10 起有官方支持，示例 UI 1.1.1|候选。显式栈适合主从和恢复。测试非 JVM 路由序列化、分栏返回和 iOS 侧滑。若失败先退到简化栈，避免同时引入两套路由。|
|MVVM、单向数据流、[Circuit](https://slackhq.github.io/circuit/)|模式可跨端，Circuit foundation 0.40.0 (12-03) 有 Android/JVM/iOS 变体|优先普通状态持有者 + 不可变 UiState + 事件。复杂同步预览可用 reducer。严格 MVI 有事件样板，Circuit 整合 Presenter 与导航但属 0.x，暂缓绑定其生命周期和 Skill。|
|[协程](https://github.com/Kotlin/kotlinx.coroutines) 与 [序列化](https://github.com/Kotlin/kotlinx.serialization)|全，1.11.0 (05-08)、1.13.0 (11-11)|成熟，Flow 驱动查询，结构化取消，避免全局作用域。JSON DTO 与导出格式独立，兼容缺字段、未知枚举并拒绝不支持的备份版本。|
|[Ktor Client](https://ktor.io/docs/client-engines.html)|全，3.6.3 (12-17)|公共超时、错误分类、解析，Android 选 OkHttp，iOS Darwin，桌面 CIO 或 OkHttp。引擎的代理、TLS 和取消需单测，直接使用 OkHttp 无法覆盖 iOS。|
|[Coil 3](https://coil-kt.github.io/coil/)|全，3.7.0 (12-08)|CMP 制品和内存/磁盘缓存，网络另配 Ktor。比自建解码队列维护量小，授权到期和用户原图生命周期仍由应用管理。|
|[Kermit](https://kermit.touchlab.co/)|全，2.2.1 (12-09)|共享日志与平台输出，可选薄封装。先规定白名单与脱敏，避免引入远程收集。区分取消、认证、限流、数据格式、磁盘与冲突错误，取消继续抛出。|
|[Compose UI 测试](https://kotlinlang.org/docs/multiplatform/compose-test.html)|官方从 1.11 支持各端 v2 测试 API|commonTest 用 kotlin.test、runTest、Ktor MockEngine。共享语义测试再配各端真实窗口与真机，不能以 JVM 测试替代 Native 链接和辅助技术。|

**可复核性**：另读取 Maven Central 的 material3、runtime (SQLDelight)、koin-core、circuit-foundation、ktor-client-core、kotlinx-coroutines-core、kotlinx-serialization-json、coil-compose、kermit 对应版本 .module。通用 JVM 库可供 Android 消费，androidNative 不能当成 Android JVM。版本发布活跃仅为维护信号，不承诺未来兼容。

## 为什么本项目选定 SQLDelight

1. 详情包含作品、发行、跨语言文字和本人记录。把列表投影、每季统计、复合键游标和同步去重写成可评审的 .sq，能直接对照 EXPLAIN QUERY PLAN。编译期类型检查覆盖不了设备运行库或错误的业务聚合。
2. [驱动文档](https://sqldelight.github.io/sqldelight/latest/multiplatform_sqlite/)列出 AndroidSqliteDriver、NativeSqliteDriver、JdbcSqliteDriver。前两者与平台 SQLite 配置有关，桌面 JDBC 另有原生库。每条路径实测 sqlite_version()、编译选项、外键、事务和临时 FTS 建表。不要拿代码生成方言当成实际引擎。
3. 开发期由 `.sq` 定义新库，三种驱动共用 [CurrentSchema](../../data/src/commonMain/kotlin/app/momently/data/CurrentSchema.kt)。没有迁移文件时，SQLDelight 生成的版本会回到 1。当前基线沿用 49，拒绝打开其他版本并保留文件。正式发布前再确定[迁移策略](https://sqldelight.github.io/sqldelight/latest/multiplatform_sqlite/migrations/)。
4. [SQLDelight 2.4.1 的 FTS5 示例](https://github.com/sqldelight/sqldelight/blob/2.4.1/docs/common/fts5_virtual_tables.md)要求注意隐藏列别名。[SQLite FTS5](https://sqlite.org/fts5.html) 的 trigram MATCH 对不足三个 Unicode 字符的子串不命中。用“异形”“三体”、含空格英文、简繁异名和一字标题测召回。先用规范化别名的等值和前缀索引，短词可限范围做包含查询。FTS 为可重建旁表，缺能力时不阻断主库迁移。
5. 对照条件：如果跨端必需相同 SQLite 特性，针对同一数据集比较 SQLDelight 驱动与 Room + bundled 的实际引擎、迁移、冷构建、增量和安装包体积。未测到差异前，不以“最佳实践”代替测试。
