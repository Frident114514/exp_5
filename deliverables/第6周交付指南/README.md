# 拾光圈｜四个课程附件撰写与汇总指南

先看[第6周八人分工](../../specs/第6周最终分工.md)，确认自己负责的场景。每人写四份个人章节，主编各汇总一份全组文档。课程提交另含实验代码和实验报告，本周先处理代码和四个附件。

## 按任务查找

| 文档 | 解决的问题 | 汇总人 |
|---|---|---|
| [01 统一格式、编号与交稿](01-统一规范与合并.md) | 文件怎么命名，怎样避免重复，如何合并 | M08 终检 |
| [02 用户故事](02-用户故事.md) | 谁需要什么，怎样算完成 | M01、M07 |
| [03 产品功能设计](03-产品功能设计.md) | 用户在哪里操作，能看到什么 | M05、M08 |
| [04 面向对象软件架构设计](04-软件架构设计.md) | 哪些类、接口和表协作，如何部署 | M01、M08 |
| [05 白盒黑盒测试](05-白盒黑盒测试.md) | 代码路径与外部行为如何验证 | M04、M06 |
| [06 运行整改与源码提交](06-运行整改与源码提交.md) | 如何脱离早期共享环境，从交付包复现 | M03、M01 |
| [07 成员 AI 提示词](07-成员AI提示词.md) | 复制给自己的 AI，按同一规范写四份稿件 | 全员 |

四份示范贯穿同一条需求 **“读者把同一条动态从 5 分改为 3 分，评分人数不增加”**。按用户故事定位需求，按产品设计找到操作，按架构追踪写入和统计，按测试核实结果。示例中标为设计、待查或待执行的项目不能作为通过证明。

## 先复用，再补缺口

- 从[已有附件初稿](../四个附件/)取用 M01、M04 相关章节，检查旧版界面、示例人物和旧数据后再合并。原始教师模板另行保留，勿覆盖。
- 阅读[项目分工](../../specs/tasks.md)、[第五周取证安排](../../specs/第五周交付文档测试安排.md)、[成员记录](../../成员任务/)及[接口契约](../../specs/contracts/)。计划说明范围，源码说明实现，测试记录说明验证情况。
- [M04 浏览器记录](../../tests/evidence/M04/week5-interaction/load-1223/h5/README.md)可示范如何关联截图、测试步骤、版本与结论。[跨模块矩阵](../../tests/evidence/M04/week5-interaction/load-1223/matrix.md)可用于查找已有用例。
- 课程模板决定最终栏目。本目录中的数量、日期和排版细节是组内建议，如有冲突以教师要求为准。

## 公开写作案例

| 资料 | 阅读重点 |
|---|---|
| [GOV.UK 选民登记用户故事](https://www.gov.uk/service-manual/agile-delivery/writing-user-stories) | 从用户目的拆出可核验的验收结果 |
| [Atlassian 产品需求文档](https://www.atlassian.com/agile/product-management/requirements) | 把目标、用户故事、设计和范围关联起来 |
| [arc42 真实项目案例](https://docs.arc42.org/examples/) | 按视图组织系统设计 |
| [HTML Sanity Checker 模块视图](https://docs.arc42.org/examples/buildingblock-hsc/)与[运行视图](https://docs.arc42.org/examples/runtime-1/) | 分开写静态职责与一次真实调用 |
| [Microsoft 手动测试用例指南](https://learn.microsoft.com/zh-cn/azure/devops/test/create-test-cases?view=azure-devops) | 将操作步骤与预期结果成对编写 |
| [JaCoCo 覆盖率指标](https://www.jacoco.org/jacoco/trunk/doc/counters.html) | 区分分支覆盖、圈复杂度和已执行路径 |
