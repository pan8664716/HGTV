plugins { `java-library` }

/**
 * Huangguo HPP 桥接内容插件。
 *
 * 加载 HGhub/HPP 单文件 JS 内容源，并把它映射到 `content-api`；不包含任何上游协议。
 */
java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

val androidHome = System.getenv("ANDROID_HOME")
    ?: "/opt/homebrew/share/android-commandlinetools"
val androidJar = providers.gradleProperty("huangguoAndroidJar")
    .orElse(System.getenv("ANDROID_JAR") ?: "$androidHome/platforms/android-36/android.jar")
    .orNull

dependencies {
    api(project(":content-api"))
    // OkHttp 3：宿主 APK 已经带进来，插件用 compileOnly 就能在运行时直接引用。
    if (androidJar != null && file(androidJar).isFile) {
        add("compileOnly", files(androidJar))
    }
    add("compileOnly", "com.squareup.okhttp3:okhttp:3.12.13")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    testImplementation("com.squareup.okhttp3:okhttp:3.12.13")
}
