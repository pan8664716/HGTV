# 动态插件通过反射加载，SPI 与宿主入口不能被 R8 改名。
-keep interface com.hgtv.star.content.api.** { *; }
-keep class com.hgtv.star.content.api.** { *; }
-keep class com.hgtv.star.content.host.** { *; }
-keep class * implements com.hgtv.star.content.api.ContentPlugin { *; }
