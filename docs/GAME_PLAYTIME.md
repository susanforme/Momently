# 游戏时长与逐次记录调研

2026-12-31，按当前客户端代码、Valve 文档与开源实现核对。下文的导入器和按小时视图是建议。当前 Momently 的平台导入保留累计时间，个人记录可填写日期、开始时间和分钟数。

## 能从哪里拿到时间

|来源|粒度与证据|适用范围|
|---|---|---|
|Steam 账号库|[Valve 的 IPlayerService](https://partner.steamgames.com/doc/webapi/IPlayerService) 提供已拥有及最近玩过的游戏。[社区维护的协议字段](https://github.com/SteamDatabase/Protobufs/blob/master/steam/steammessages_player.steamclient.proto) 有累计分钟、最近两周、最近游玩时间及各系统累计值。|可以显示总时长和最近玩过。两周是滚动窗口。最近游玩的时间戳不能定位过去每一局。单游戏查询有 AppID 关联限制，家庭儿童会话接口也不能当作普通用户全库历史接口。|
|Steam 桌面日志|[SteamPlaylogViewer](https://github.com/QK777/SteamPlaylogViewer) 及其[解析实现](https://github.com/QK777/Steam-gameprocess_log-viewer/blob/main/index.html) 用 AppID 首次加入进程到移出运行列表配对。[Linux 社区示例](https://github.com/PraxTube/steam-session-calculator) 同样利用本机的 `logs/gameprocess_log.txt`。|本机日志仍在时能找回部分起止时间。可能轮转、截断或含多个账号。运行进程的时间可能包含启动器、暂停和挂机。此途径优先在桌面做用户选文件导入，需实测三个系统的日志样本。|
|Epic 账号、Legendary|[Epic Web API 目录](https://dev.epicgames.com/docs/web-api-ref) 未见开放给任意客户端的全库逐次历史。[Heroic 的实现](https://github.com/Heroic-Games-Launcher/HeroicGamesLauncher/blob/main/src/backend/storeManagers/legendary/playtime.ts) 读取每个 artifact 的累计秒数，提交开始与结束是另一个方向。[Legendary 库清单](https://github.com/legendary-gl/legendary/blob/master/legendary/cli.py) 本身不保证带时长。|现有 EpicPlaytime 按 artifact 取最大累计值再转分钟，保留该逻辑。不能把账号秒数、清单和 Heroic 本地时长相加，或用更新时间推断整局。|
|Heroic 启动和退出|[启动器脚本钩子](https://github.com/Heroic-Games-Launcher/HeroicGamesLauncher/blob/main/src/backend/launcher.ts) 可报告游戏标识、运行器和开始或结束阶段。|适合以后记录通过 Heroic 启动的游戏。显式配置后只采集白名单标识和时间，不上传命令、路径或环境变量。启动失败、缺失退出事件需核对。|
|Playnite GameActivity|[Playnite SDK](https://api.playnite.link/docs/api/Playnite.SDK.Events.OnGameStoppedEventArgs.html) 提供持续秒数。插件[逐局汇总导出](https://github.com/Lacro59/playnite-gameactivity-plugin/blob/master/source/Services/GameActivityExport.cs) 提供游戏、来源、DateSession、PlaytimeSeconds。[日期格式化](https://github.com/Lacro59/playnite-plugincommon/blob/master/CommonPluginsShared/Plugins/PluginExportCsv.cs) 可能输出无偏移的本地时间。|已有插件记录的 Windows 用户可以一次导入多平台历史。读取逐局汇总，忽略性能采样。需适配本地化表头和重复时长列，询问来源时区。同名且无 AppID 时只提供候选。扣过暂停的时长不能还原实际在哪一分钟暂停。|

上述社区代码说明有可用的数据形态。未在个人 Steam、Epic 账户或真实 Playnite 历史上验证覆盖率，也未发现官方承诺可回溯任意账号的完整逐小时记录。

## 如何复用现有实现

1. **先读现成的历史**。桌面用户选择 Steam 日志或 Playnite 逐局 CSV，指定归属账号、设备与时区。只提取结构化时间、来源和游戏标识。按现有平台关联匹配，预览新增、重复、歧义和不完整记录，用户确认才入库。保留手动跳过。未来可选 Heroic 本地启动事件。移动端接收已确认记录，无需读取其他应用的私有目录。
2. **保留原始精度**。有明确起止的场次持久化 UTC 起止和来源时区。仅有开始和有效时长时，另存秒数与精度标志。进程重复启动不产生多局。没有结束时间或遇到夏令时歧义的记录进入待核对，不用当前时间补齐。
3. **每局只计一次**。优先用来源会话 ID。无 ID 时以账号、游戏标识、来源、设备和稳定时间生成重复导入键。重复导入同一文件应为零新增。不同来源或手记的重叠区间先关联或核对，保留个人笔记。同步传输确认后的会话和撤销标记，不传原日志。先按同一作品、账号、平台去重再聚合。
4. **同一事件生成日表和小时表**。现有 `PlatformActivitySource` 提供按日期的 `PlatformInterval`，`SqlGameLibrary.platformActivity` 目前传空区间。可把经确认的会话按统计时区切片提供给 `gameLedger`，与游戏详情 `sessionStats()` 共享去重结果。小时表必须从带时刻的会话生成，无法从已经聚合的每日分钟还原。跨午夜不增加游玩次数。先按秒分摊再处理分钟舍入，保证总数一致。夏令时按真实时间轴计算。
5. **保留无法确定日期的部分**。例如 Steam 总计 100 小时，只找到 12 小时不重复日志，总览仍是 100 小时，趋势图显示有日期的 12 小时，其余 88 小时标为未定位。仅当账号、时间范围与统计口径一致时才做差。若日志超出平台总量，标记口径差异。两次拉取增长 60 分钟只能说明两次快照数值相差 60 分钟。离线延迟上报、计数回退和跨设备重叠都需要保留原始信息。

## 最小验收样例

- 当地 23:40 开始，次日 01:10 结束。只增加一局，第一天 20 分钟，第二天 70 分钟，小时分布依次为 20、60、10 分钟。
- 开局记录含两个 PID，结束只出现一次移出运行列表。预览一局。重复文件、轮转日志重叠、两台设备导入同一文件都不得重复累计。
- 确认前退出、取消或跳过不写场次。仅有累计值的游戏有状态和总时长，不产生当天游戏记录。
- 有手动记录时以用户选择为准。外部记录关联到手记后，日期、笔记和评分不被静默改写。
