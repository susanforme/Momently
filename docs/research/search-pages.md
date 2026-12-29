# 全局搜索的大库验证

## 决策

首屏取排序后的前 51 行，展示 50 行。第 51 行只用于判断是否还有结果。点击列表底部的「加载更多结果」后，下一次查询取前 101 行。每次使用同一条 SQL 的完整排序前缀，排序依次按标题（SQLite NOCASE）、类别和本地 ID。两次请求之间有新增、移入回收站或标签变更时，后一次结果能反映当时的完整顺序。加载失败保留已有结果并允许原地重试。

这样能限制首屏跨数据库边界的数据量，代价是查看越深，重复读取的前缀越长。大量连续翻页时需要重新评估游标分页和数据失效策略。分类列表不在本次验证范围内。

## 复测方法

在项目根目录执行以下命令。桌面测试使用随应用提供的 JDBC 驱动。

```sh
./gradlew :data:desktopTest --tests '*SearchPagingTest*' --info
```

[SearchPagingTest](../../data/src/desktopTest/kotlin/app/momently/data/SearchPagingTest.kt) 用相同夹具对比完整和分批读取，输出实际生成 SQL 的 `EXPLAIN QUERY PLAN` 及两次查询的观察耗时。测试断言游标返回的行数、排序前缀、活动日期与收藏等筛选组合、插入和回收后的结果，不设机器相关的耗时门槛。

Linux 桌面 JDBC 实跑中，混合一万项的完整读取耗时 103.43 ms，首屏耗时 25.84 ms。首屏 SQL 游标实际返回 51 行，扩大到 100 项时返回 101 行。两项数据测试均通过。耗时是测试进程中的单次观察值，包含 JDBC、协程调度和模型映射。

## SQLite 对照实验

Linux 环境下使用 Python sqlite3 连接 SQLite 3.53.1 内存数据库，按项目 `.sq` 文件建表、建索引，执行 [findMedia](../../data/src/commonMain/sqldelight/app/momently/db/Search.sq) 查询。沿用上述测试的夹具，四类各 2,500 项，共 10,000 项，另有 2,500 次观看、1,250 个自定义字段和 834 个标签。标题重复、大小写混合，所有标题包含英文 moon 与汉字「月」。全类别、其余筛选关闭。完整读取和首屏交替执行，各预热两次，以下为随后九次从执行至读取全部返回行的中位耗时。数值仅代表这一环境和夹具，未覆盖磁盘、Kotlin 映射、图片或界面绘制。

| 搜索文本 | 匹配行 | 全量读取 | LIMIT 51 |
| --- | ---: | ---: | ---: |
| moon | 10,000 | 38.04 ms | 12.96 ms |
| 月 | 10,000 | 38.63 ms | 12.97 ms |
| no matches | 0 | 42.50 ms | 39.00 ms |

实验中两种读取方式的前 51 行完全一致。大量命中时，限制返回行数减少了排序保留量与数据传输。零命中时仍需要检查各媒体名称、资料和关联字段，单次实验中的时间差不能用于推断其改善幅度。

查询计划节选如下。

```text
CO-ROUTINE e
COMPOUND QUERY
SCAN m
SEARCH v USING INDEX viewing_history (movie_id=? AND watched_on>? AND watched_on<?)
SCAN g
SEARCH gs USING INDEX game_history (game_id=? AND played_on>? AND played_on<?)
SCAN e
SEARCH d USING COVERING INDEX sqlite_autoindex_media_trash_1 (media_kind=? AND media_id=?)
SEARCH f USING INDEX sqlite_autoindex_custom_field_1 (media_kind=? AND media_id=?)
SEARCH l USING INDEX sqlite_autoindex_metadata_link_1 (media_kind=? AND media_id=?)
USE TEMP B-TREE FOR ORDER BY
```

日期、回收站及扩展字段子查询存在可用的关联索引，四类聚合仍涉及扫描和临时排序。计划展示可用路径，未启用的日期条件在运行时可短路。

## FTS5 的适用边界

当前保留字面子串检索，包括单字中文、英文 ASCII 大小写折叠和 `%`、`_`、`!` 转义。在同一 SQLite 构建中创建 `fts5(text, tokenize='trigram')` 并写入「月之海 Ocean」，`MATCH` 查询「月」和「之海」都返回 0 行，「月之海」和「cea」均返回 1 行。对同一表执行 `EXPLAIN QUERY PLAN`，`LIKE '%cea%'` 得到 `VIRTUAL TABLE INDEX 0:L0`，加上与现有查询相同的 `ESCAPE '!'` 后只剩 `VIRTUAL TABLE INDEX 0:`。这些现象符合 [SQLite trigram 文档](https://sqlite.org/fts5.html#the_trigram_tokenizer) 所述限制。

因此暂不将 FTS5 作为必需依赖。若真实大库的长词或零命中查询在目标设备上持续影响体验，再验证可重建的三元组候选索引、原条件复检、短词回退，以及各端 SQLite 的能力检测和索引维护成本。
