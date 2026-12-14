buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("com.umeng.umsdk:apm-plugin:2.0.0")
    }
}

plugins {
    id("com.android.application") version "8.11.0" apply false
    kotlin("android") version "2.1.20" apply false
    kotlin("jvm") version "2.1.20" apply false
}

/**
 * P2-05：模块依赖方向检查。
 *
 * AGENTS.md 规则：`core ← shared ← feature-shell ← app` 单向，不允许反向或横向。
 * 违反方向的依赖会让底层模块间接依赖 UI，拆层失败。这里按 build.gradle.kts 里
 * 的 `project(":…")` 引用逐模块校验，CI 与本地 `check` 一起跑。
 */
val moduleLayers = mapOf(
    "core" to 0,
    "content-api" to -1,
    "player-api" to 0,
    "content-host" to 1,
    "player-host" to 1,
    "player-exo" to 1,
    "player-system" to 1,
    // 纯 JVM 测试模块：直引内核决策源文件，无 project 依赖，不参与打包。
    "player-kernel-test" to 1,
    "content-plugin-hongguo" to 1,
    "content-plugin-huangguo" to 1,
    "hongguo-sign" to 1,
    "shared" to 2,
    "feature-shell" to 3,
    "app" to 4,
)

tasks.register("checkDependencyDirection") {
    group = "verification"
    description = "验证模块依赖方向单向（core ← shared ← feature-shell ← app）"
    doLast {
        val problems = mutableListOf<String>()
        for ((module, layer) in moduleLayers) {
            // rootProject 就是 `android/`，这里不能再拼一层 `android/`。
            val gradleFile = file("$module/build.gradle.kts")
            if (!gradleFile.exists()) continue
            val text = gradleFile.readText()
            val regex = Regex("""project\(":([a-zA-Z0-9_-]+)"\)""")
            for (match in regex.findAll(text)) {
                val target = match.groupValues[1]
                val targetLayer = moduleLayers[target] ?: continue
                if (targetLayer < layer) continue
                problems.add(
                    ":$module (layer $layer) 不应依赖 :$target (layer $targetLayer)"
                )
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "模块依赖方向违反 AGENTS.md 规则：\n" + problems.joinToString("\n") { "  $it" }
            )
        }
        println("模块依赖方向检查通过：${moduleLayers.size} 个模块全部单向。")
    }
}

// 让所有子项目的 `check` 都带上模块依赖方向护栏，避免只在手动执行时才发现越界依赖。
subprojects {
    afterEvaluate {
        tasks.matching { it.name == "check" }.configureEach {
            dependsOn(rootProject.tasks.named("checkDependencyDirection"))
            dependsOn(rootProject.tasks.named("checkSourceHeaders"))
        }
    }
}

/**
 * AGENTS.md 要求所有 `.kt` / `.java` 源文件第一行是同一句 SPDX 声明。
 * 这里扫描 `src/main` 与 `src/test`，防止动态插件或内核源码漏加。
 */
tasks.register("checkSourceHeaders") {
    group = "verification"
    description = "校验源文件第一行包含 MIT SPDX 声明（GPL 派生文件按例外白名单校验）"
    doLast {
        val expected = "// SPDX-License-Identifier: MIT"
        val expectedGpl = "// SPDX-License-Identifier: GPL-3.0-only"
        // GPL 派生文件白名单：源自 drpys（GPL-3.0）的适配文件保持 GPL-3.0-only，
        // 与项目 MIT 主体并存（见 README License 一节的例外声明）。
        val gplExceptions = setOf(
            // 路径相对 Gradle 根目录（android/）。
            "core/src/main/kotlin/com/hgtv/star/core/crypto/MediaCrypto.kt",
        )
        val problems = rootDir.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java") }
            .filter { "src${File.separator}main" in it.path || "src${File.separator}test" in it.path }
            .filter {
                val relative = it.relativeTo(rootDir).invariantSeparatorsPath
                val required = if (relative in gplExceptions) expectedGpl else expected
                it.useLines { lines -> lines.firstOrNull() != required }
            }
            .map { it.relativeTo(rootDir).path }
            .toList()
        check(problems.isEmpty()) {
            "缺少第一行 SPDX 声明：\n" + problems.joinToString("\n") { "  $it" }
        }
        println("SPDX 源文件头检查通过。")
    }
}

/**
 * 构建环境自检。
 *
 * Gradle 8.14 只支持到 JDK 23，而本机默认的 `java` 可能更新（实测 JDK 26）。
 * 那种情况下 Gradle 自己抛的异常只有一行 `26.0.2`——既不说哪个组件不支持，也不说怎么办，
 * 排查成本远高于这一句检查。
 *
 * 不做 `jvmToolchain(17)`：toolchain 在没装 JDK 17 的机器上会去自动下载，
 * 对离线构建是新的失败点。这里只做**快速失败 + 明确指引**，构建仍然用调用方的 JDK。
 */
run {
    val major = JavaVersion.current().majorVersion.toIntOrNull() ?: 0
    if (major < 17 || major > 23) {
        throw GradleException(
            "需要 JDK 17–23，当前是 ${JavaVersion.current()}（$major）。\n" +
                "macOS Homebrew 安装的 JDK 17 可用：\n" +
                "  JAVA_HOME=/opt/homebrew/Cellar/openjdk@17/17.0.20.1/libexec/openjdk.jdk/Contents/Home ./gradlew ...\n" +
                "或在项目根目录执行 `echo 17 > .java-version` 并用 jenv / asdf 切换。"
        )
    }
}
