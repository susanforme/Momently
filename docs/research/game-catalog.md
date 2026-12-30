# 游戏资料和图库

## 交互与所有权

游戏详情选择「补全游戏资料和图片」→ 选择来源 → 填入本次凭据或粘贴有权使用的 JSON → 查询 → 对照版本 → 预览待补字段 → 一次保存。桌面 Tab 按界面顺序移动，移动端表单支持滚动和系统返回。密钥始终遮挡，切换来源和关闭面板时丢弃，不进偏好、数据库、日志或备份。只有主动查询才联网。外部 ID 先于标题，标题、原名、平台和发行年只对候选排序，重名不自动合并。

无结果可改词。限流后等待再查，权限失败更换凭据，关闭弹窗取消网络请求。清除旧结果再查。错误和空态用读屏实时区域。选择候选只列出将填入的缺项，用户可逐项取消，已有个人字段及图片永不覆盖。写入前事务重读当前条目与来源，过期拒绝，回到详情重新核对。保存后可用现有编辑器修订或清空。来源、原文、编号及导入时间跟随采用字段，手动修改后不继续把修改值标为来自外部。图片按用途预览候选与作者，点开来源查看，不自动缓存或分发。

## 参考和边界

- 已关联 Steam AppID 或 IGDB 页面的游戏默认查 [Wikidata](https://www.wikidata.org/wiki/Wikidata:Licensing)。只发送外部编号，读取结果与结构化详情时均核对外部声明。无需账号和密钥。

- [RAWG](https://rawg.io/apidocs) 的个人非商业计划要求在使用数据的页面保留回链。个人 API key 经官方要求的 key 参数传递，仅访问固定 HTTPS 域名，拒绝重定向。未携带密钥的查询实测 401。详情中提供作品链接。禁止将目录另行分发。
- [IGDB](https://api-docs.igdb.com/) 要求在 Twitch 注册 Confidential 应用。仅接受用户自备的 Client-ID 和已签发的短期 App Access Token，客户端不接收 Client Secret，不代办令牌签发。令牌到期需重新提供。仅查询游戏目录，用户需遵守 Twitch 与 IGDB 协议。
- [SteamGridDB OpenAPI](https://www.steamgriddb.com/static/openapi.yml) 核对 v2 的游戏 ID、Steam AppID、自动补全和四类图片查询。使用个人 Bearer key。无密钥访问 games/steam/400 返回 401。作者与来源保留在候选中，API 访问本身不授予图片再分发权。尚未确认批量存储条款，图库输出默认仅预览。
- [MobyGames](https://www.mobygames.com/api/subscribe/) 旧 v1 已弃用。核对 [v2 规范](https://documenter.getpostman.com/view/39086103/2sAY55Zci2) 后仅使用 Hobbyist 支持的基本字段，凭据按 Postman 的 api_key 头传入。支持游戏 ID、Steam AppID、标题和获许可的本机 JSON，按应用内每次请求间隔 5.1 秒控制频率，保留 Data by MobyGames.com 回链。未提供密钥时 v2 返回 401。禁止转售或重打包数据。
- [PCGamingWiki](https://www.pcgamingwiki.com/wiki/PCGamingWiki:Copyrights) 授权页面在核验环境返回 403。保留公开网页，未开放技术资料抓取。[Giant Bomb](https://giantbomb.com/api) 官方公告明确 Games、Releases 等接口不可用，仅可浏览公开网页。


## 交接

在线读取采用个人授权和固定 HTTPS 主机。Steam 与 Epic 商店搜索链接只在点击后交给系统浏览器，核验样例均返回 HTTP 200，不代表账号同步或导入。限流和服务繁忙提示稍后重试，查询失败不会改库。无真实密钥环境仅验证公开文档、未登录错误及模拟响应，订阅账号成功路径仍需实测。

- A 使用游戏字段与 game_fact_origin 的 provider、external_id、field_name、assigned_value、original_title、saved_at。只有当前字段仍等于 assigned_value 才显示归属。内部 Wikidata ID 为数字部分，展示为标准 QID。RAWG 与 MobyGames 资料再展示需附来源链接，重打包目录或图像未经许可不可用。
- C 迁移时保留 game_fact_origin 外键及来源回链，游戏备份中的 origins 保留当前字段归属，原始图片和凭据不会写入该字段。GameCatalogClient.images 返回 GridImage，附用途、作者、语言、来源页面、尺寸及预览限制。SteamGridDB 候选只限当前会话，禁止同步、导出或永久存储。
