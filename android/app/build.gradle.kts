import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import java.util.Properties
import javax.inject.Inject

plugins { id("com.android.application"); kotlin("android") }
apply(plugin = "com.efs.sdk.plugin")
val signingProperties = Properties().apply { val config = rootProject.file("keystore.properties"); if (config.exists()) config.inputStream().use { load(it) } }
fun signingValue(env: String, key: String): String? = System.getenv(env) ?: signingProperties.getProperty(key)
fun signingFile(value: String?): java.io.File? = value?.let { raw ->
    val candidate = File(raw)
    if (candidate.isAbsolute) candidate else rootProject.projectDir.resolve(raw)
}

android {
    namespace = "com.hgtv.star"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.hgtv.star"
        minSdk = 19
        // 钉在 29：这是**传统存储模式**（`requestLegacyExternalStorage`）还能生效的最高版本，
        // 而传统模式下一个 `WRITE_EXTERNAL_STORAGE` 就等于整个 `/sdcard` 的读写权——
        // 会话镜像因此可以写自建的 `/sdcard/.hgtv/`（卸载不删），重装后直接恢复登录。
        // 30 起该开关被忽略，10 及以上就只能写自己的 `Android/data`（卸载必删）。
        // 代价：Google Play 要求 34+，本应用是自签分发、不进 Play，不受影响。
        targetSdk = 29
        multiDexEnabled = true
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
        versionCode = System.getenv("HGTV_VERSION_CODE")?.toInt() ?: 110
        versionName = System.getenv("HGTV_VERSION_NAME") ?: "1.5.0"
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        create("delivery") {
            storeFile = signingFile(signingValue("HGTV_KEYSTORE", "storeFile"))
            storePassword = signingValue("HGTV_STORE_PASSWORD", "storePassword")
            keyAlias = signingValue("HGTV_KEY_ALIAS", "keyAlias")
            keyPassword = signingValue("HGTV_KEY_PASSWORD", "keyPassword")
        }
    }
    buildTypes {
        // 两个构建类型都要钉主 dex：minSdk 19 时 Dalvik 在 MultiDex.install 之前只能看到 classes.dex，
        // 被 R8 改名/裁剪过的启动链路一旦落到第二个 dex，4.4 上会直接 NoClassDefFoundError。
        // debug 也用发布签名：这样 `adb install -r` 能在「线上正式包」和「本地调试包」之间
        // 直接覆盖安装，不必先卸载（卸载会清掉本机记录、收藏、登录态，验证时要重新走一遍）。
        // 代价：debug 包与正式包共用同一个签名密钥，不能再靠签名区分渠道；本项目自签分发，
        // 没有别的渠道，因此没有影响。密钥缺失时（例如没配 keystore.properties 的机器）
        // 回落到默认 debug 签名，构建不会因此失败。
        getByName("debug") {
            multiDexKeepProguard = file("multidex-keep.pro")
            signingConfig = runCatching { signingConfigs.getByName("delivery") }
                .getOrNull()?.takeIf { it.storeFile?.exists() == true && it.storePassword != null && it.keyAlias != null }
                ?: signingConfigs.getByName("debug")
        }
        getByName("release") { multiDexKeepProguard = file("multidex-keep.pro"); signingConfig = signingConfigs.getByName("delivery"); isMinifyEnabled = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }
    kotlinOptions { jvmTarget = "1.8" }
    lint {
        // targetSdk 钉在 29 是刻意的（见上面的注释：传统存储模式要它才能写 /sdcard/.hgtv/）。
        // `ExpiredTargetSdkVersion` 只在「上架 Google Play」这一前提下成立，本应用自签分发、
        // 不进 Play；不关掉它，`assembleRelease` 的 lintVitalRelease 会直接中断打包。
        disable += "ExpiredTargetSdkVersion"
    }
    packaging {
        // 协程与 OkHttp 4 都会带进来一批 `META-INF/versions/**` 与 license 文件；
        // 前者是 Java 9 多版本 jar 的入口，AGP 已经按 minSdk 选好，重复打包只会触发
        // `checkDuplicateClasses`；后者纯文本，对运行时无用。
        resources.excludes += setOf(
            "META-INF/versions/**",
            "META-INF/*.kotlin_module",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/AL2.0",
            "META-INF/LGPL2.1",
            "META-INF/*.version",
        )
        jniLibs.useLegacyPackaging = true
    }
    androidResources {
        // debug 随包本地插件本身是 zip；避免再次压缩以加速打包和冷启解包。
        noCompress += listOf("hgtvc", "hgtvk")
    }
}

abstract class PrepareDebugPluginsTask : DefaultTask() {
    @get:InputFiles abstract val contentApiJar: ConfigurableFileCollection
    @get:InputFiles abstract val coreJar: ConfigurableFileCollection
    @get:InputFiles abstract val hongguoSignJar: ConfigurableFileCollection
    @get:InputFiles abstract val hongguoPluginJar: ConfigurableFileCollection
    @get:InputFiles abstract val huangguoPluginJar: ConfigurableFileCollection
    @get:InputFiles abstract val playerApiJar: ConfigurableFileCollection
    @get:InputFiles abstract val kernelSources: ConfigurableFileCollection
    @get:InputFiles abstract val versionFiles: ConfigurableFileCollection
    @get:InputFiles abstract val helperScript: ConfigurableFileCollection
    @get:Input abstract val repoRootPath: Property<String>
    @get:Input abstract val sdkDirPath: Property<String>
    @get:Input abstract val androidJarPath: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val execOperations: ExecOperations

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        execOperations.exec {
            commandLine(
                "python3",
                helperScript.singleFile.absolutePath,
                "--repo-root", repoRootPath.get(),
                "--sdk-dir", sdkDirPath.get(),
                "--android-jar", androidJarPath.get(),
                "--content-api-jar", contentApiJar.singleFile.absolutePath,
                "--core-jar", coreJar.singleFile.absolutePath,
                "--hongguo-sign-jar", hongguoSignJar.singleFile.absolutePath,
                "--hongguo-plugin-jar", hongguoPluginJar.singleFile.absolutePath,
                "--huangguo-plugin-jar", huangguoPluginJar.singleFile.absolutePath,
                "--player-api-jar", playerApiJar.singleFile.absolutePath,
                "--output-dir", out.absolutePath,
            )
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        val hasLocalContentPlugins = listOf(
            "content-plugin-hongguo",
            "content-plugin-huangguo",
            "hongguo-sign",
        ).all { rootProject.file("$it/build.gradle.kts").isFile }
        val repoRoot = rootProject.projectDir.parentFile
        val sdkDir = android.sdkDirectory
        val androidJar = file("${sdkDir}/platforms/android-${android.compileSdk}/android.jar")
        if (hasLocalContentPlugins) {
            val prepareTask = tasks.register<PrepareDebugPluginsTask>("prepare${variant.name.replaceFirstChar { it.uppercase() }}Plugins") {
                group = "build"
                description = "Build and bundle all local content & player kernel plugins into debug assets."
                contentApiJar.from(project(":content-api").tasks.named("jar").map { it.outputs.files })
                coreJar.from(project(":core").tasks.named("jar").map { it.outputs.files })
                hongguoSignJar.from(project(":hongguo-sign").tasks.named("jar").map { it.outputs.files })
                hongguoPluginJar.from(project(":content-plugin-hongguo").tasks.named("jar").map { it.outputs.files })
                huangguoPluginJar.from(project(":content-plugin-huangguo").tasks.named("jar").map { it.outputs.files })
                playerApiJar.from(project(":player-api").tasks.named("bundleLibCompileToJarDebug").map { it.outputs.files })
                kernelSources.from(
                    fileTree(rootProject.file("player-ijk/src/main")) { include("**/*.java") },
                    fileTree(rootProject.file("player-media3/src/main")) { include("**/*.java") },
                    fileTree(rootProject.file("player-mpv/src/main")) { include("**/*.java") },
                )
                versionFiles.from(
                    File(repoRoot, "tools/content-plugins/version.json"),
                    File(repoRoot, "tools/huangguo-content-plugin/version.json"),
                )
                helperScript.from(File(repoRoot, "tools/build_debug_plugins.py"))
                repoRootPath.set(repoRoot.absolutePath)
                sdkDirPath.set(sdkDir.absolutePath)
                androidJarPath.set(androidJar.absolutePath)
                outputDir.set(layout.buildDirectory.dir("generated/debugPluginsAssets/${variant.name}"))
            }
            variant.sources.assets?.addGeneratedSourceDirectory(prepareTask, PrepareDebugPluginsTask::outputDir)
        }
    }
}

// efs 扩展由 APM 插件注册，字段没有 setter；Kotlin DSL 下按声明类反射写入。
// 白名单限定应用自身代码，避免给三方库插桩并控制包体积。
run {
    val ext = extensions.getByName("efs")
    val extClass = Class.forName("com.efs.sdk.plugin.EfsExtension")
    fun put(name: String, value: Any?) {
        extClass.getDeclaredField(name).apply { isAccessible = true }.set(ext, value)
    }
    put("enable", true)
    put("whiteList", listOf("com.hgtv.star"))
    put("blackList", emptyList<String>())
}

dependencies {
    // 页面实现与三态 renderer 都在 :feature-shell；本模块只做「装壳 + 启动路由」。
    implementation(project(":feature-shell"))
    implementation(libs.androidx.core)
    // P2-01：shared 的 OkHttp 降为 implementation 后，app 直接引用了 Dns 超类需要自己的依赖。
    implementation(libs.okhttp)
    implementation("androidx.multidex:multidex:2.0.1")
    implementation(libs.androidx.vectordrawable)
    // ART 基线 profile 的落盘者（见 `src/main/baseline-prof.txt`）。
    //
    // 作用链：AGP 把 `baseline-prof.txt` 编成 APK 里的 `assets/dexopt/baseline.prof`，
    // 这个库在**首次启动后**把它写进本应用的 `cur` profile 目录；系统随后的
    // `bg-dexopt`（这台盒子上 `pm.dexopt.bg-dexopt=speed-profile`）就会按它做 AOT，
    // 之后每次冷启动都是编译过的代码——否则 `speed-profile` 遇到空 profile 什么都不编，
    // 应用永远跑在解释执行 + JIT 上（实测 `Displayed +3s380` vs 编译过 `+837ms`）。
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    // 友盟 U-App 统计 + U-APM（崩溃 / ANR / 性能）。
    implementation("com.umeng.umsdk:common:9.4.4")
    implementation("com.umeng.umsdk:asms:1.4.1")
    implementation("com.umeng.umsdk:apm:1.5.2")
}

/**
 * 架构护栏：页面/共享层不允许再直接引用 ExoPlayer。
 * Exo 只存在于 `:player-exo` 编译期内置模块；IJK / MPV / Media3 仍是动态内核。
 */
tasks.register("verifyNoExoImports") {
    doLast {
        val roots = listOf(
            "feature-shell", "shared",
            "player-system", "player-api", "player-host", "core",
        )
        val hits = roots.flatMap { root ->
            fileTree(rootProject.file(root)) {
                include("**/*.kt", "**/*.java", "**/build.gradle.kts")
            }.filter { file ->
                val text = file.readText()
                if (file.name.endsWith(".kts")) {
                    // Gradle 依赖坐标；`:player-exo` 是唯一允许声明 Exo 依赖的模块。
                    text.contains("exoplayer-core") ||
                        text.contains("exoplayer-ui") ||
                        text.contains("exoplayer-hls")
                } else {
                    // 只查真正的 import，注释里提到 ExoPlayer 不算越界。
                    text.contains("import com.google.android.exoplayer2")
                }
            }.map { it.relativeTo(rootProject.rootDir).path }
        }
        check(hits.isEmpty()) {
            "页面/共享层不允许引用 ExoPlayer：\n" + hits.joinToString("\n")
        }
    }
}
