# M03 测试证据（2026-12-03 全量更新）

范围：媒体上传校验（JPEG/PNG/WebP/MP4）、安全存储键与防目录穿越、64KB 有界流式传输、`HEAD`/`ETag 304`/HTTP Range（`200`/`206`/`416`）读取、未发布/已删动态媒体防泄露、与 M02 动态模块真实 `MediaPort`/`PostAccess` 事务绑定/解绑、24 小时超时清理、流异常与数据库回滚清理、**X03 创新扩展（MP4 盒解析、等比缩略图、双模式 HLS 分段播放列表、管理员媒体存储统计与清理）**，以及**全组主工程 `src/backend` 编译打包验证**。  
执行者：潘铭伟（M03）。环境：Windows 11、JDK 21.0.7、Maven 3.9.12、Spring Boot 3.5.16、Flyway 11.7.2 + H2（`MODE=MySQL`）空库迁移。

## 实际结果

| 执行 | 实际结果 | 证据 |
| --- | --- | --- |
| 前置依赖构建 | M02 `posts-module` 编译安装至本地 Maven 仓库成功 | [2026-12-03 完整执行日志](2026-12-03-verify.log) |
| X03 创新单元测试 | `MediaInnovationUnitTest`：3 个测试全部通过（MP4 时长/分辨率/FastStart 解析、1200x800 PNG 等比缩略图、Byte-Range HLS 与路径穿越拦截） | [创新单元测试报告](edu.szu.moments.mediatest.MediaInnovationUnitTest.txt)、[XML](TEST-edu.szu.moments.mediatest.MediaInnovationUnitTest.xml) |
| 输入、魔数与 Range 测试 | `MediaInputAndRangeTest`：17 个测试全部通过（0 失败/0 错误/0 跳过） | [单元测试报告](edu.szu.moments.mediatest.MediaInputAndRangeTest.txt)、[XML](TEST-edu.szu.moments.mediatest.MediaInputAndRangeTest.xml) |
| M02+M03 跨模块集成测试 | `MediaIntegrationTest`：10 个测试全部通过（覆盖 `C01`–`C06`、`HEAD`/`ETag 304`/缩略图/Meta/HLS 206 字节拼接还原、管理员统计与一键清理） | [集成测试报告](edu.szu.moments.mediatest.MediaIntegrationTest.txt)、[XML](TEST-edu.szu.moments.mediatest.MediaIntegrationTest.xml) |
| **合计与 JAR 审查** | **共 30 个自动化测试全部通过（0 失败/0 错误/0 跳过）**；`media-module-0.1.0-SNAPSHOT.jar` 打包成功且确认不含任何测试夹具 | [2026-12-03 完整执行日志](2026-12-03-verify.log) |
| **全组主工程编译打包** | `src/backend`（`moments-backend`，80 个生产 Java 文件含 M01+M02+M03+M04 + 全部测试类含 `MediaMainAppIntegrationTest`）编译及打包通过 | [主工程构建日志](2026-12-03-main-backend-build.log) |

## 与必做用例及创新验收的对应

| 用例 | 自动化测试方法 | 结论与边界 |
| --- | --- | --- |
| M03-C01 文件边界 | `acceptsValidJpegPngWebpAndMp4AtExactSizeBoundary`、`rejectsImageAndVideoExceedingConfiguredLimitsWith413`、`C01_uploadsValidFormatsAndRejectsOversizedFilesWithoutResidue` | 图片 10 MB / 视频 50 MB 边界准确，超限返回 `413 FILE_TOO_LARGE` 且无数据库或磁盘残留 |
| M03-C02 类型校验 | `rejectsNullOrEmptyFileWith400`、`rejectsUnsupportedDeclaredMimeWith415`、`rejectsSpoofedMagicBytesAndMismatchedExtensionsWith415`、`C02_rejectsInvalidTypeSpoofedMimeAndUnauthorizedRolesWithoutResidue` | 空文件返回 `400`，非法格式、伪造魔数及扩展名不匹配返回 `415`，未登录返回 `401`，管理员返回 `403` |
| M03-C03 文件读取 | `C03_blocksPendingAndDeletedPostMediaWhileAllowingPublishedMedia`、`C03_hidesMediaWhenAdminDeletesPostOrAuthorIsDisabled` | 仅 `ACTIVE` 且父动态/作者均为 `ACTIVE`（`PostAccess.requireVisible`）可公开读取；`PENDING`、删帖、禁用均返回 `404` |
| M03-C04 视频 Range | `parsesValidByteRangesCorrectly`、`rejectsInvalidOrUnsatisfiableRangeWith416`、`C04_supportsFullAndByteRangeStreamingForPublishedMp4And416ForInvalidRange` | 无 Range 返回 `200 OK`，合法范围返回 `206` 与精确切片，越界返回 `416` |
| M03-C05 归属与绑定 | `C05_enforcesMediaOwnershipPreventsReuseAndSupportsEditKeepAndReplace` | 联合 M02 `POST /posts` 与 `PATCH /posts/{postId}` 验证盗用 `403`、重复 `409`、解绑停止读取 |
| M03-C06 清理和失败 | `C06_cleansOnlyExpiredPendingAndEditRemovedMediaWhileKeepingActiveAndFreshMedia`、`C06_cleansUpFilesOnStreamFailureAndDatabaseTransactionRollback` | 推进 24h 仅清理超时项；流中断与事务回滚均自动清理物理文件及 `.derived/` 缓存 |
| **X03 创新扩展** | `MediaInnovationUnitTest`（3 项）+ `X03_supportsHeadEtag304ThumbnailMetaAndByteRangeHlsReassembly` + `adminMediaStatsAndCleanupEnforceAdminRoleAndRemoveDerivedCaches` | 验证 MP4 时长/分辨率/FastStart、等比缩略图、RFC 8216 `#EXT-X-BYTERANGE` 206 切片还原原视频、ETag 304 及管理员统计清理 |

## 重现命令

```sh
# 1. 运行 M03 30 项单元与 M02+M03 跨模块集成测试
python src/backend/modules/media/scripts/run_media_tests.py

# 2. 验证全组后端主工程编译与打包
cd src/backend && mvn -B -ntp -DskipTests compile test-compile package
```

## 尚未执行的现场环境联调项

- 本机未启动 MySQL 8.4 守护进程（Docker 未运行且无本地 `mysqld`）与 FFmpeg 二进制：跨模块集成测试基于 Flyway + H2（`MODE=MySQL`）与 `JAVA_BYTERANGE_HLS` 降级引擎完成；`MediaMainAppIntegrationTest` 已编入主工程，可在配置 MySQL 8.4 的机器上通过 `src/backend/scripts/verify_mysql.ps1` 直接执行。
- 与 M06/M07 小程序真机/浏览器实跑截图及同伴按 `src/README.md` 从零复现验收签名待现场补充。
