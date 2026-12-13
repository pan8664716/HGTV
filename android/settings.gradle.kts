pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "HGTV"

/**
 * 模块边界（依赖方向单向，不允许反向或横向依赖）：
 *
 * ```
 * content-api（纯 Java 内容平台 SPI）
 *      ↑
 * content-host（插件安装 / DexClassLoader / 兼容性校验）
 *      ↑
 * player-api（纯 Java 接口）
 *      ├── player-host（目录 / 下载 / DexClassLoader / 错误归一）──┐
 *      └── player-exo / player-system（内置内核，编译期直接引用）──┤
 *                                                                  ↓
 * content-plugin-hongguo（红果协议 + 动态插件适配器）← core（纯 JVM：UI 模型 / 书库 / 通用播放状态）
 *      ← shared（Android 公共层）← feature-shell（三态页面）← app
 * ```
 *
 * - `:content-api`   内容平台 SPI；纯 Java，动态插件与宿主共用。
 * - `:content-host`  内容插件目录、安装、DexClassLoader 与兼容性判定。
 * - `:player-api`    播放内核 SPI；只含 Android / Java 类型，动态内核与宿主共用。
 * - `:player-host`   内核目录、安装、动态加载、兼容性判定；不依赖任何播放引擎。
 * - `:player-exo`    内置 ExoPlayer 2.19.1；目录结构同动态内核，但编译期直接引用。
 * - `:player-system` 内置系统 MediaPlayer 内核；代码保留，当前阶段不注册、不参与选择。
 * - `:content-plugin-hongguo` 红果协议实现与插件适配器：内容仓库、账号/登录、加密、网络、会话、投屏与播放探测；
 *   只构建为 `.hgtvc` 插件包，不随 APK 打包；用户从内容平台页下载后由 DexClassLoader 加载。
 * - `:hongguo-sign` 红果请求签名实现（V5 / Medusa / Argus / Ladon / Passport）；
 *   只打进 `.hgtvc`，不进入宿主 APK。
 * - `:core`          UI 模型、本机书库、通用播放状态机与内容网关；零 Android 依赖。
 * - `:shared`        账号 / 会话 / 收藏 / 进度 / 封面 / 播放传输 / 弹幕渲染 / 调试面板。
 * - `:feature-shell` 三态壳层：TV / 手机页面与 renderer 工厂。
 * - `:app`           Application、启动路由、Manifest、图标与签名。
 *
 * 当前阶段由 `PlayerKernels.DYNAMIC_KERNELS_ENABLED` 统一关闭动态内核：只注册内置 Exo，
 * 不拉目录、不装 `.hgtvk`、不在设置里暴露内核选择；IJK / Media3 / MPV 源码与宿主代码保留。
 */
include(
    ":content-api", ":content-host",
    ":player-api", ":player-host",
    ":player-exo", ":player-system",
    ":player-kernel-test",
    ":core", ":shared", ":feature-shell", ":app",
)

// 内容插件源码只保留在本机；目录存在时参与本地构建，缺失时宿主仍可构建。
listOf("content-plugin-huangguo", "content-plugin-hongguo", "hongguo-sign")
    .filter { file("$it/build.gradle.kts").isFile }
    .forEach { include(":$it") }
