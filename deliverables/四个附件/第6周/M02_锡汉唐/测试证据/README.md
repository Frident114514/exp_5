# M02 测试证据索引

|编号|版本、日期、环境|范围与来源|
|---|---|---|
| E01 | a2ead38，2026-12-26；本机、JDK 21.0.10、Maven、临时 MySQL 8.4 | 真实 HTTP/JWT；[执行摘录](E01-执行摘录.txt)、[JUnit 测试列表](E01-JUnit.csv)。仅选 WeekThreeFeedIntegrationTest，12 通过，空库 V1–V19。 |
| E02 | 2026-11-18；独立 M02 模块、MySQL 8.4.9；仓库原记录未标注提交 | [原始证据](../../../../../tests/evidence/M02/README.md)，M02-C01～06；夹具范围。含首次失败及修复复测。 |

| E03 | 2026-12-27；89eb6c9 加同提交新增测试；隔离 MySQL 8.4 | [WB-M02-04 复测](E03-WB-M02-04-复测.txt)：补测通过；同类定向回归 13 项通过。Spring 仓储 Bean 与事务测试，不涉及页面或 HTTP 错误响应。 |

| E04 | 2026-12-27；80f074a；隔离 MySQL 8.4；合成动态 | [广场接口实测](E04-广场接口实测.txt)：组合过滤 HTTP 200，不匹配的类型与业务状态组合 HTTP 400；两次均为公开接口请求。 |

E03 配图：[JUnit 测试代码](../图片素材/E03-WB-M02-04-测试代码.png) · [执行结果](../图片素材/E03-WB-M02-04-测试结果.png)。

源码：`src/backend/src/test/java/edu/szu/moments/posts/WeekThreeFeedIntegrationTest.java`。WB-M02-04 的补测为 E03；E01 原始结果保留。没有运行公网、H5 或微信真机，也未操作线上数据。JDK 路径按本机安装设置 JAVA_HOME；从仓库根目录执行摘录中的命令。

- [E05 产品截图复核](E05-产品截图复核.md)（课程源码包基线 `dcfaa4d`）
