# TMDB 季集与图库

**交互**　已连接 TMDB 的电影或剧集详情显示别名及外部编号。点击图库打开只读候选，按元数据首选语言、无文字图片、其他语言排序。点选一张才请求预览，键盘或触摸均可操作。剧集可从季目录选择普通季或特别篇，展开分集简介、演职员与剧照。列表滚动不改变个人记录。关闭、系统返回或切换来源立即丢弃预览并取消未完成请求。加载为空时显示空态，失败可原地重试。使用材料按钮的焦点与读屏语义，预览有文字说明。手选封面、本地编号、观看状态和评价均不由此处写入，无需撤销。

**契约**　详情沿用已有的限时缓存、断开清理和备份排除规则。使用 [电影别名](https://developer.themoviedb.org/reference/movie-alternative-titles) 的 titles 与 [剧集别名](https://developer.themoviedb.org/reference/tv-series-alternative-titles) 的 results。季号来自详情本身，保留第 0 季。仅在用户选择后按需读取[季与分集](https://developer.themoviedb.org/reference/tv-season-details)，核对剧集 ID、季号和季 ID。向本地匹配模块交付标准化候选，分集外部编号与本地编号分离。多个来源的同一编号不能直接建立观看关联。

**图片**　[电影图片](https://developer.themoviedb.org/reference/movie-images)、[剧集图片](https://developer.themoviedb.org/reference/tv-series-images) 与剧照按[官方配置](https://developer.themoviedb.org/reference/configuration-details)选择适用的尺寸。只接收固定 HTTPS 主机、受限文件名和 JPEG/PNG，不跟随重定向。令牌仅用于 TMDB API。预览不写图库或磁盘，不进入导出。候选的来源、语言、角色和原始像素可交给图片模块，后续用途需另核对许可。1 张默认海报仍使用既有缓存流程。

**验证边界**　通过官方接口定义与本地 MockEngine 样本验证格式和拒绝条件。没有真实用户令牌时，不宣称已验证线上账号、语言覆盖或图片权利。
