plugins { `java-library` }

/**
 * 内容平台 SPI。
 *
 * 只放 Java 接口与不可变 DTO，**不依赖 Kotlin、Android、OkHttp 或 org.json**：
 * 动态插件与宿主必须共用同一份 ABI，插件作者只编这一个 jar 就能接入。
 */
java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
