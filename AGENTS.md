# 仓库指南

## 分支工作流与开发铁律

- 所有开发代码必须在 `dev` 分支进行；禁止直接向 `main` 提交开发代码。
- `main` 只接收测试全部通过的合并结果；合并前必须完整运行单元测试、Lint 和构建检查。
- 调试问题时禁止使用截图功能；用日志、异常栈、单元测试、ADB 输出和真机复现路径定位问题。
- 新增代码不得为了实现新功能而引入其他 bug；改动必须保持既有行为稳定，影响面先想清楚。
- 每次代码修改完成后立即本地提交，保证每一步可以回退；不要把多批无关改动堆在一个提交里。

## 项目结构与模块组织

这是以 `android/` 为 Gradle 根的多模块 Android 项目。主要边界如下：`content-api`（纯 Java 插件 SPI）、`content-host`、`player-api`、`player-host`、`core`（纯 JVM 模型与状态）、`shared`（Android 公共层）、`feature-shell`（TV/手机 UI）、`app`（Manifest、启动、路由与签名）。动态插件源码位于 `content-plugin-hongguo`、`content-plugin-huangguo`、`hongguo-sign`；播放内核源码位于 `player-ijk`、`player-media3`、`player-mpv`。构建脚本和版本元数据在 `tools/`，生成的 APK 放入 `outputs/`。依赖方向必须单向：`core ← shared ← feature-shell ← app`。

## 构建、测试与开发命令

使用 JDK 17–23，并配置 Android SDK。

- `./android/gradlew -p android test` — 运行全部 JVM 单元测试。
- `./android/gradlew -p android :core:test` — 快速运行核心模块测试。
- `./android/gradlew -p android :app:lintRelease` — 运行 Release Lint。
- `./android/gradlew -p android :app:assembleDebug` — 构建调试 APK，并打包本地调试插件。
- `./android/gradlew -p android :app:assembleRelease` — 构建签名 Release APK。
- `./android/gradlew -p android :app:verifyNoExoImports` — 校验共享层没有越界引用 ExoPlayer。
- `tools/build-kotlin.sh` — 测试、Lint、构建并复制 Release APK 到 `outputs/`。
- `tools/content-plugins/build.sh` — 构建 `.hgtvc` 内容插件与目录。
- `tools/player-kernels/build.sh` — 构建动态 `.hgtvk` 播放内核。
- `tools/version.sh version` — 读取唯一的应用版本号。

## 编码风格与命名规范

使用四空格缩进，Kotlin/JVM 目标为 1.8。所有 `.kt` 和 `.java` 源文件第一行必须有 `// SPDX-License-Identifier: GPL-3.0-only`。沿用现有包名：应用模块使用 `com.hgtv.star.*`，播放内核使用 `com.hgtv.kernel.<engine>`。保持 `content-api` 不依赖 Android/Kotlin，`player-api` 只允许 Java/Android 类型。不要添加反向依赖或横向依赖。

## 测试指南

单元测试使用 JUnit 4，位于各模块的 `src/test/kotlin` 或 `src/test/java`。测试类按生产行为命名，例如 `PlaybackControlsTest.kt`。优先覆盖状态机、协议解析、插件契约、版本兼容和回归场景。当前没有 Android instrumented tests；框架和 UI 行为仍需真机验证，但不要用截图替代可检查的日志。影响 API、插件、播放、共享状态或壳层路由的改动，合并前必须通过测试。

## 提交与合并规范

提交标题使用祈使语气，优先采用 Conventional Commit，例如 `feat: add episode selector` 或 `fix: handle expired kernel versions`。提交内容必须聚焦，同一提交只解决一个问题。PR 必须写清目的、用户可见影响、关联问题、构建/测试结果和验证步骤。插件和内核版本只通过对应版本文件或内核工厂递增，禁止多处手写副本。

## 安全与配置提示

签名材料通过 `android/keystore.properties` 或 `HGTV_KEYSTORE`、`HGTV_STORE_PASSWORD`、`HGTV_KEY_ALIAS`、`HGTV_KEY_PASSWORD` 提供。这些文件和值必须留在本地环境，禁止提交仓库。不要提交证书、密钥、令牌、本地 SDK 路径或生成出来的插件二进制。
