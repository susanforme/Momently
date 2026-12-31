# Momently 协作约定

当前已获准实施项目，按[规划](docs/PLAN.md)与[交互设计](docs/DESIGN.md)逐步交付，当前重点是四类媒体的离线记录和管理。

- **范围**：只面向 macOS、Windows、Linux、Android、iOS。Kotlin Multiplatform、Compose Multiplatform、Material 3、SQLite + SQLDelight。三桌面共享产品形态，移动共享信息架构，保留平台习惯。
- **纯客户端**：Momently 永久不建设或依赖自有后端、托管代理、令牌中转或云函数。无账号、无网络也能管理本地记录。第三方连接由用户主动配置。不得把应用共享密钥打包进客户端。
- **边界**：领域层定义媒体身份、用户记录和端口。持久化和各 Provider 实现端口。展示层依赖领域，设计系统不依赖具体业务。其他个人业务未来独立建模，避免提前构建插件系统。
- **源集**：commonMain 只使用目标交集，不引用 Android Context、JVM 文件 API、UIKit 或服务 SDK。androidMain、iosMain、desktopMain 接入系统能力。优先接口注入，必要时才用 expect/actual。UI 文案资源化，中英与元数据语言分离。
- **数据**：SQLite 是本地读取依据。写入事务化，验证外键、索引和当前版本的持久化。后台执行阻塞操作。
- **开发期兼容性**：只维护当前开发版。直接修改 SQLDelight 的 `.sq`、接口和数据格式，不维护旧版迁移、回填或兼容分支。数据库发生不兼容变更时递增 `CurrentSchema.version`，所有平台使用同一版本。验证新建、重启、当前格式备份恢复和拒绝不匹配的库，禁止静默清空或覆盖。正式发布前再确定兼容基线与升级策略。
- **外部来源**：每家独立 Adapter 和 Mapper，外部 ID 带实体类型和作用域。保留来源、版本、手动覆盖和冲突。未实测的写回默认关闭。远端删除不能级联删除个人记录。Emby 与 Jellyfin 必须支持并用，按实例和用户隔离，禁止默认跨服务转发。第三方备份独立于媒体库同步，禁止同步正在使用的 SQLite 文件。
- **同步确认**。手动检查、定时检查与后台任务仅可更新来源快照、检查日志和断点。不得自动修改个人记录、服务器状态或把一个账号的状态直接转发至另一个账号。已看优先仅决定建议方向。支持一次确认本批所选项、跳过及手动处理。每次写入前重新验证，重试需重新预览。
- **图片与安全**：记录来源、署名、授权和到期策略。自有文件与缓存分离。凭据交平台安全存储，日志与导出不含密钥或鉴权 URL。日志不记录私人内容，个人数据导出须由用户主动发起。保持证书验证。
- **交互先行**：先给出目标、完整路径、状态、错误恢复、撤销、焦点及无障碍验收，再实现页面。样式经 token 和基础组件。桌面覆盖鼠标、键盘和窗口变化，移动覆盖系统返回、手势与安全区。
- **控件复用**。按[共用控件和验收路径](docs/DESIGN.md#共用控件和验收路径)选择 Stitch 组件。页面新增 Material 控件时明确应用主题、形状、尺寸和状态反馈。保留平台输入、焦点和读屏语义。
- **工作流程**：先读相关文档与现有变更，选已安装且适用的项目 Skill。直接使用现有工作区，仅在用户明确要求时创建 worktree。记录重要决策、证据与取舍。小步改动，更新文档。
- **验证**：初期优先交付可用流程，实际构建并运行与改动直接相关的测试，跨平台回归交给 GitHub Actions 异步执行，不等待全矩阵才开始下一项。共享用例覆盖各目标，平台适配需实际运行。核实用例数量和结果，分列通过、失败、跳过和环境阻塞。文档检查、编译、模拟器与真机证据分别报告。分别比较编译耗时与运行时启动、列表、内存、数据库表现。

## Git conventions

- Use the authenticated contributor's own GitHub identity for both author and committer. Verify the repository-local identity before committing. Never substitute a bot identity or hardcode the owner's identity for other contributors.
- Write commit subjects, bodies, footers and code comments in English. Localized UI strings and product documentation keep their intended languages. Leave vendored files unchanged.
- Use Conventional Commits: `type(scope): imperative summary`. Scope is optional. Keep subjects within 72 characters, without a final period. Examples: `feat(media): log repeat movie viewings`, `test(data): verify SQLite persistence after reopening`.
- Commit cohesive changes after relevant checks. For this workspace, push verified milestones to main with a fast-forward update. Do not rewrite published commits without explicit authorization.
