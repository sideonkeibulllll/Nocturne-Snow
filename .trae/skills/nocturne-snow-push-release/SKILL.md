---
name: nocturne-snow-push-release
description: 长夜听雪（Nocturne Snow）项目的提交、推送与发布流程。当用户要求提交、推送、打标签或发布本项目时使用。强制规则：推送必须打版本标签且不发 GitHub Release；推送前构建 release APK，APK 不上传不提交；版本号用 0.0.0 三段式、满十进一；APK 复制到工作区 release/ 目录方便查找。
---

# 长夜听雪推送与发布流程

## 仓库信息
- 远程：`origin` -> `https://github.com/sideonkeibulllll/Nocturne-Snow.git`
- 主分支：`main`
- 包名：`com.nocturne.snow`

## 版本号规则
- 格式：`大版本.中版本.小更新`（`0.0.0`），标签带 `v` 前缀，如 `v0.4.2`
- 满十进一：`0.0.9 -> 0.1.0`，`0.9.9 -> 1.0.0`
- 标签版本必须与 `app/build.gradle` 的 `versionName` 一致，`versionCode` 每次递增

## 硬性规则
1. 每次推送必须打标签，只推标签，不创建 GitHub Release（不要执行 `gh release create`）
2. 每次推送前必须构建 release APK：`.\gradlew.bat :app:assembleRelease`
3. APK 不上传：不提交、不推送、不作为 Release 资产（`*.apk` 已在 `.gitignore` 中，`release/` 整目录被忽略）
4. 构建产物复制/移动到工作区 `release/`：`release/NocturneSnow-v<versionName>-release.apk`（只留本地，`_fileserve.py` 从 release/ 走 8904 端口分发）
5. 推送前跑单测：`.\gradlew.bat :app:testDebugUnitTest`，不绿不发版
6. 提交信息用中文，说明本次改动

## 操作步骤
1. 修改 `app/build.gradle`：更新 `versionName` 与 `versionCode`
2. 单测 + 构建：`.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease --console=plain`，确认单测全绿、产物生成在 `app/build/outputs/apk/release/app-release.apk`
3. 复制 APK：`Copy-Item app/build/outputs/apk/release/app-release.apk release/NocturneSnow-v<versionName>-release.apk -Force`
4. 检查改动：`git status`、`git diff --stat`，确认没有误提交 build 产物、`local.properties`、`.tmp_*`、`release/`
5. 提交：`git add -A` 后 `git commit -m "<中文说明>"`
6. 打标签：`git tag v<versionName>`
7. 推前查重名：`git ls-remote --tags origin`，有重名就顺延小版本
8. 推送代码与标签：`git push origin main`，再 `git push origin v<versionName>`
9. 汇报：版本号、标签名、提交哈希、APK 本地路径（不上传）
10. 设备在线时（`adb devices` 有 device）：`adb -s <serial> install -r release/NocturneSnow-v<versionName>-release.apk` 直接装机

## 实测经验（2026-12-29 / 12-31，v0.4.1、v0.4.2 跑通）

### 环境
- 本机 JDK 21 直接跑 AGP 8.12.3，不用另装 JDK 17
- Gradle wrapper 8.14.3（腾讯镜像）随仓库提交；`local.properties` 不入库，新机手写 `sdk.dir=C\:\\Users\\tianming\\AppData\\Local\\Android\\Sdk`
- 依赖：Compose BOM 2025.10.01 · Room 2.8.2（KSP `2.2.20-2.0.4`，必须和 Kotlin 2.2.20 配对）· minSdk 26 / targetSdk 36
- 单模块工程（只有 `:app`），测试全在 `app/src/test/`

### 签名与装机
- `signingConfigs.release` 沿用本机 debug keystore（`~/.android/debug.keystore`，口令 android），release 包可直接覆盖已装的 debug/release 包并保留数据
- 用户偏好：后续一律发 release APK（`_ui.py` 的 install 也优先 release）
- 装机：`adb -s <serial> install -r <apk 路径>`；无 adb 设备时只做构建 + 单测，真机验证交给主人的测试清单，别硬等 adb
- 设备 `7dd683dd`（OPPO / ColorOS，Android 16，1080×2400）；若 `adb install` 报 `Failure [-99]` 或 `No UID ... in user 0`，让主人打开开发者选项「USB 安装」再试

### 本地分发
- `release/` 被 `.gitignore` 忽略，只放 APK；`python _fileserve.py`（默认 8904）提供局域网下载，支持 Range/206
- release/ 里历史遗留的 debug 包（v0.1.0/v0.2.0）不用清理，后续只放 release 包

### 版本记录
- v0.1.0（745480f）：初始工程
- v0.1.0-complete（59b4cb3）：初始完整版
- v0.2.0（129bf6b）：0.2.0 版本
- v0.2.1（b37ba47）：AI 工作区 MCP、多模态看图、模型列表与 AI 发表情/文件能力
- v0.3.0（da0851a）：chore: 发布 0.3.0 版本
- v0.4.1（959d233）：0.4.0 改动（看图修复、输入框改版、MCP 看图、视频消息）+ 0.4.1 微调（朋友圈视频、邀请/管理员提示收敛、解包仅管理员、朋友圈删除权限）+ 新增发版 skill
- v0.4.2：七项改动（删 InfoBanner 改「设置 → 关于」、撤回仅本人 5 分钟、群管理员仅同住成员、群精华跨世界共享、转发/引用/归属小字、群权限开关等，DB 升到 v13）

### 注意
- 调试截图 `.tmp_*.png`、临时解包目录 `.tmp_*` 提交前删干净
- 工作记录 `.workbuddy/` 不入库
- `.trae/skills/` 随仓库提交（不在 .gitignore 里），换机也能延续这套流程
- 多轮未发版的改动合并成一次发版时，版本号取最终值（如 0.4.0 + 0.4.1 微调合并发 v0.4.1），提交说明里写清涵盖内容
- 单测绿不绿别只看 BUILD SUCCESSFUL：从 `app/build/test-results/testDebugUnitTest/*.xml` 汇总 tests/failures/errors 数量确认
- 构建是 UP-TO-DATE 时用 `Get-FileHash` 对比 `app/build/outputs/apk/release/app-release.apk` 与 `release/NocturneSnow-v<版本>-release.apk`，一致就不用重复复制
- 提交信息可用多个 `-m` 分段：标题一行 + 改动要点；tag 打在提交后，再分别 push main 与 tag
- 推送后 `git ls-remote --tags origin` + `git status -sb` 确认远程 tag 与本地同步
