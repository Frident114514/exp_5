# M02 测试证据索引

|编号|版本、日期、环境|范围与来源|
|---|---|---|
| E01 | a2ead38，2026-12-26；本机、JDK 21.0.10、Maven、临时 MySQL 8.4 | 真实 HTTP/JWT；[执行摘录](E01-执行摘录.txt)、[JUnit 测试列表](E01-JUnit.csv)。仅选 WeekThreeFeedIntegrationTest，12 通过，空库 V1–V19。 |
| E02 | 2026-11-18；独立 M02 模块、MySQL 8.4.9；仓库原记录未标注提交 | [原始证据](../../../../../tests/evidence/M02/README.md)，M02-C01～06；夹具范围。含首次失败及修复复测。 |

源码：`src/backend/src/test/java/edu/szu/moments/posts/WeekThreeFeedIntegrationTest.java`。重放的异常反序列化路径只是用例设计；本轮未执行。没有运行公网、H5 或微信真机，也未操作线上数据。JDK 路径按本机安装设置 JAVA_HOME；从仓库根目录执行摘录中的命令。
