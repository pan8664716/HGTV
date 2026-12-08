plugins { kotlin("jvm") }
kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
    }
}
java { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }
dependencies {
    // 内容平台 SPI：红果适配器实现它，动态插件与宿主共用同一份 ABI。
    api(project(":content-api"))
    // 与 app 模块同一版本：`core` 的网关/模型仍被 app 直接复用，两条版本线会在
    // `checkDebugDuplicateClasses` 上撞车。
    implementation("com.squareup.okhttp3:okhttp:3.12.13")
    compileOnly("org.json:json:20240303")
    // 状态机与调度器抽象只用 `coroutines-core`（纯 JVM），不依赖 Android。
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
