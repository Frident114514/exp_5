# 12 月 19 日 · 创作足迹与预约公开时间复验

M04 梁国浩。基线 `85594bd`，JDK 21、MySQL 8.4、Flyway V1–V16。每轮新建独立 MySQL 容器，临时数据目录，测试结束销毁。关闭模型，使用 Spring Boot 随机端口 HTTP 和真实 MySQL。JVM 时区仅在各自子进程设置。未操作共享数据或修改主机时间。

## 原因与实测

此前 M04 自测 JDBC URL 显式传入 UTC 连接和会话参数，遗漏了标准脚本的不带时区参数 URL。此次与 scripts/verify_mysql.ps1 一致，使用 jdbc:mysql://127.0.0.1:临时端口/moments。修复前上海 JVM 定向 19 项中 5 失败、0 错误、0 跳过。两类现象均由默认 Connector/J 连接时区随 JVM 改变引起。

- posts.created_at、appointments.publish_at 和 deadline 为 DATETIME(6)，不保存时区。Hibernate 的 hibernate.jdbc.time_zone 已为 UTC。M06 AppointmentEntity.publishAt 用 Instant，调用创建接口提交 2026-12-19T09:22:03.281809Z，库中为 2026-12-19 09:22:03.281809，写入正确。
- MySQL 会话 SYSTEM，系统 UTC。Connector/J 默认 LOCAL，上海 JVM 下，JdbcTemplate 绑定查询的当前时间得到 2026-12-19 16:22:03.327328，实际 UTC 08:22:03.327328。SQL 比较 publish_at <= ? 为真，提前公开。UTC_TIMESTAMP 生成的夹具也会被这个查询错误比较。
- 对上海周一 2026-12-14 00:00 的 Instant（12 月 13 日 16:00Z），JdbcTemplate 绑定得到 12 月 14 日 00:00，夹具也写成 00:00。月初 12 月 1 日 00:00 同理。筛选参数与夹具同偏八小时，周期内帖数仍为 2。PostStatsController 再从 UTC 转到北京时间取 DATE 时，前一秒与零点被归入同一天。因此原断言失败在 ALL 的 activeDays，而非本周或本月的 postCount。
- 主工程 application.yml 在 Hikari 驱动属性中指定 connectionTimeZone=UTC、forceConnectionTimeZoneToSession=true。驱动绑定、读取、会话和 Hibernate 统一 UTC，业务日仍按上海时区分组。DATETIME 不自动转换，效果来自绑定和读取的统一。无 DDL 或历史数据改写。部署需检查 URL 未覆盖上述设置；历史数据如需处理，应先核对来源及备份。

## 五项最小复现与归属

| 用例 | 数据与实际结果 | 预期及复核位置 |
| --- | --- | --- |
| appointmentFootprintAcrossWeek | 周一前后各 1 秒的夹具，GET 足迹 ALL 200，活跃 1 天 | 2 天。M04 MediaMainAppIntegrationTest.checkAppointmentBoundary 与 PostStatsController.VISIBLE |
| appointmentFootprintAcrossMonth | 月末 23:59:59 和月初 00:00，同上 | 2 天，前月 1 条、本月 2 条。M04 同一分组与绑定 |
| visibilityAndParticipationAgreeAcrossPublicEntrances | 插入未来 1 小时预约，标签 HOT 列表 200 返回 6 条，多出预约帖 6 | 5 条。M02 DatabasePublicPostQuery.VISIBILITY 的 :now |
| scheduledAppointmentMustStartFromAnUnpublishedPost | POST 预约 201，预约详情匿名 404、本人 SCHEDULED，作者请求 /posts/15 却 200 PUBLIC 且 DEADLINE_PASSED | 公开帖子详情 404。M06 预约写入正确，M02 同一公开查询的时间绑定偏移 |
| authorPageFiltersStatusBeforePaginationAndAdminDeletionIsImmediate | 作者有一条 1 小时后截止的开放预约，作者页 OPEN 筛选 200 返回空列表，缺帖 68 | 应返回该帖。M02 DatabasePublicPostQuery.BUSINESS 的 deadline<=:now 误判，失败发生在删除前 |

共同修复点为主工程数据源，未修改 M02 过滤规则、M06 预约流程或原失败断言。公开时刻测试先通过真实接口预约未来一小时，分别用 UTC LocalDateTime 和 JDBC Timestamp.toInstant 核对数据库，再仅将隔离记录的 publish_at 调整为 UTC_TIMESTAMP(6)，保留 SCHEDULED。前后检查广场、匿名详情、作者公开页、搜索、本人足迹。

## 复验方式与样本

在 src/backend 中使用本机 macOS 的 Maven Wrapper。按仓库 verify_mysql.ps1 的流程用 Docker 启动全新 MySQL 8.4，只绑定回环随机端口，创建专用数据库及随机用户密码，配置 MOMENTS_DB_URL、MOMENTS_DB_USER、MOMENTS_DB_PASSWORD、随机 JWT 与临时媒体目录。无 JDBC URL 时区参数。每条命令单独建库，执行后销毁，-o 使用本地依赖缓存。

```sh
JAVA_TOOL_OPTIONS=-Duser.timezone=Asia/Shanghai sh ./mvnw -B -o -ntp -Dtest=PostStatsTest,MediaMainAppIntegrationTest,WeekThreeFeedIntegrationTest test
JAVA_TOOL_OPTIONS=-Duser.timezone=UTC sh ./mvnw -B -o -ntp -Dtest=PostStatsTest,MediaMainAppIntegrationTest,WeekThreeFeedIntegrationTest test
JAVA_TOOL_OPTIONS=-Duser.timezone=Asia/Shanghai sh ./mvnw -B -o -ntp verify
JAVA_TOOL_OPTIONS=-Duser.timezone=UTC sh ./mvnw -B -o -ntp verify
```

- 上海 JVM 定向测试中 publish_at 为 2026-12-19 09:22:51，JDBC 读取 Instant 为 2026-12-19T09:22:51Z。UTC JVM 对应 09:23:24 与 09:23:24Z，两次会话都是 +00:00。广场、作者页、搜索均从不含目标 ID 变为包含，详情从 404 到 200。足迹概览由 1 帖变 2 帖（另有普通帖）。
- 北京时间 12 月 13 日周日 23:59:59 与 14 日周一 00:00:00 对应 UTC 15:59:59 和 16:00:00。四条预约数据分别为倒填、延迟、上周已发布、尚未发布。M03 /postcards/latest 返回 weekStartDate 为 2026-12-07、postCount 为 1，M04 WEEK 首日 2 条，其余 6 天为 0。ALL 两个活跃日共 3 条，未公开的第四条排除。只核验实际明信片周期及计数，文案采用关闭模型时的回退。
- 11 月 30 日 23:59:59 到 12 月 1 日 00:00:00 的北京时间月界使用相同四种场景。MONTH 返回 31 天，首日 2 条，其余补零。ALL 按月汇总 11 月 1 条、12 月 2 条。两个时区的定向 HTTP 输出见[实际样本](timezone-samples.json)，其中 WEEK、MONTH 为各自独立夹具返回的完整 data，公开前后为 ALL 的 overview。

## 回归结果

| JVM | 范围 | 总计 | 失败 | 错误 | 跳过 | 构建 |
| --- | --- | ---: | ---: | ---: | ---: | --- |
| Asia/Shanghai | 修复前定向 | 19 | 5 | 0 | 0 | FAILURE |
| Asia/Shanghai | 定向 | 19 | 0 | 0 | 0 | SUCCESS |
| UTC | 定向 | 19 | 0 | 0 | 0 | SUCCESS |
| Asia/Shanghai | 完整 verify | 142 | 0 | 0 | 0 | SUCCESS |
| UTC | 完整 verify | 142 | 0 | 0 | 0 | SUCCESS |

定向覆盖 PostStatsTest、MediaMainAppIntegrationTest、WeekThreeFeedIntegrationTest，已包含在完整回归中。四轮修复后样本逐字段相同。共享进程、历史数据库及 M05 真机不在隔离测试范围内。
