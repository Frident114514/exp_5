# 拾光圈实验代码包

本目录对应课程提交中的“实验代码”。本次先整理源码和运行入口，实验报告暂不编写。

## 包含内容

- `src/backend/`：Java 21、Spring Boot、Flyway、MySQL 服务端主工程、模块源码、迁移脚本和后端测试。
- `src/miniapp/`：uni-app、Vue 3、TypeScript 用户端，包含 H5 和微信小程序构建入口、页面、公共组件及前端测试。
- `src/admin-web/`：Vue 3、TypeScript、Vite 管理后台。
- `cloud-deploy/`：已脱敏的部署脚本和运行辅助脚本。
- `specs/`：接口契约、数据设计、任务分工和决策记录。
- `tests/performance/`：可复用的压力测试脚本，不包含历史压测输出。
- `SOURCE_PACKAGE_README.md`：压缩包内的复现说明。

## 明确排除

压缩包不包含 `.git`、`node_modules`、`target`、`dist`、本地 `data`、数据库文件、真实密钥、真实账号、运行日志和大体积历史测试证据。这样可以避免把个人环境或敏感数据带入课程提交物。

## 成员交接

源码包由 M03 负责运行入口和脚本整理，M01 负责独立解压复核。前端页面由 M05 负责用户端，M08 负责管理后台。四份 Word 附件仍按[第六周最终分工](../../specs/第6周最终分工.md)分别补齐后再合稿。
