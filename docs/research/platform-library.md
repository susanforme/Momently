# 游戏平台导入与核对

游戏 → 添加 → 从平台导入。保留原有本机和在线搜索、未购买作品与手动入口。Steam 可用个人 Web API Key 和 SteamID64 查询可见游戏，选择记住才在成功校验后保存。断开仅删除本设备凭据。Epic 可选择 Legendary 输出或本机安装清单。桌面选择授权目录后只读取符合名称的清单。安装信息不能证明拥有，也没有可信的游玩时长。没有时长的项目显示未知。

读取时可以取消，失败可以重试、改选文件、换账号，拒绝访问或空结果不影响原记录。预览按身份匹配，支持搜索、批量选中安全项、单条跳过和全部取消。时长倒退或与已有场次重叠需逐项明确选中，歧义身份先修正。提交时禁用重复操作并复核，变化后需重读。确认后展示结果，打开详情核对各版本和最近快照，新增可移入回收站。已有时长更新没有整批撤销。

移动端支持系统返回，桌面支持 Esc、Tab、空格。可滚动列表中整行可选，读屏提供来源、状态、时长与选择语义。密钥不出现在 URL、保存状态或日志。

[Steam Web API 授权](https://partner.steamgames.com/doc/webapi_overview/auth) 允许 x-webapi-key 请求头。[GetOwnedGames](https://partner.steamgames.com/doc/webapi/IPlayerService) 仅返回账号可见的内容。[Epic Ecom](https://dev.epicgames.com/docs/epic-games-store/services/ecom/ecom-overview) 无法据此确认可访问他人的整库及累计时长。按 [Legendary list --json](https://github.com/derrod/legendary/blob/master/legendary/cli.py) 的主条目读取，嵌套 DLC 不当成独立本体。禁止读取启动器凭据。
