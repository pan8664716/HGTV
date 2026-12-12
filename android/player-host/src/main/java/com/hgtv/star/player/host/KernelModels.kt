// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import com.hgtv.star.player.api.PlayerKernelBehavior
import com.hgtv.star.player.api.PlayerKernelCapabilities
import com.hgtv.star.player.api.PlayerKernelDescriptor
import com.hgtv.star.player.api.PlayerSeamlessMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 内核包 / 目录项的同一份元数据。
 *
 * 内置内核没有 `url`，动态内核有；安装到本机后 `url` 只作为“从哪来”的记录，
 * 真正加载用的是 [KernelInstallation.artifact]。
 */
data class KernelManifest(
    val id: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val apiVersion: Int,
    val minSdk: Int,
    val abis: List<String>,
    val entryClass: String,
    val vendor: String,
    val capabilities: List<String>,
    val sizeBytes: Long,
    val sha256: String,
    val description: String,
    val url: String?,
    /**
     * manifest 格式版本（kernel.json 顶层 `schema` 字段）。
     *
     * * `<= 1`：旧格式。behavior 段缺失或只有部分字段，宿主按已知内核 id
     *   推断缺省值（见 [Companion.legacyBehaviorById]）。
     * * `>= 2`：新格式。behavior 必须自述，缺省一律中性值，**绝不查 id**——
     *   新增内核不再需要改宿主的 id 分支。
     */
    val schema: Int = 1,
    val behavior: PlayerKernelBehavior = PlayerKernelBehavior.defaults(),
) {
    fun toDescriptor(builtIn: Boolean = false): PlayerKernelDescriptor =
        PlayerKernelDescriptor.builder()
            .id(id)
            .displayName(name)
            .versionName(versionName)
            .versionCode(versionCode)
            .apiVersion(apiVersion)
            .minSdk(minSdk)
            .abis(abis.toTypedArray())
            .entryClass(entryClass)
            .vendor(vendor)
            .capabilities(PlayerKernelCapabilities.of(*capabilities.toTypedArray()))
            .behavior(behavior)
            .builtIn(builtIn)
            .sizeBytes(sizeBytes)
            .sha256(sha256)
            .build()

    fun toJson(): JSONObject = JSONObject()
        .put("schema", schema)
        .put("id", id)
        .put("name", name)
        .put("versionName", versionName)
        .put("versionCode", versionCode)
        .put("apiVersion", apiVersion)
        .put("minSdk", minSdk)
        .put("abis", JSONArray(abis))
        .put("entryClass", entryClass)
        .put("vendor", vendor)
        .put("capabilities", JSONArray(capabilities))
        .put("sizeBytes", sizeBytes)
        .put("sha256", sha256)
        .put("description", description)
        .apply { url?.let { put("url", it) } }
        .apply { put("behavior", Companion.behaviorToJson(behavior)) }

    companion object {
        private val ID_PATTERN = Regex("[a-z][a-z0-9_.-]{1,31}")

        fun fromDescriptor(descriptor: PlayerKernelDescriptor): KernelManifest = KernelManifest(
            id = descriptor.id(),
            name = descriptor.displayName(),
            versionName = descriptor.versionName().orEmpty(),
            versionCode = descriptor.versionCode(),
            apiVersion = descriptor.apiVersion(),
            minSdk = descriptor.minSdk(),
            abis = descriptor.abis().toList(),
            entryClass = descriptor.entryClass().orEmpty(),
            vendor = descriptor.vendor().orEmpty(),
            capabilities = descriptor.capabilities().values().toList(),
            sizeBytes = descriptor.sizeBytes(),
            sha256 = descriptor.sha256().orEmpty(),
            description = "",
            url = null,
            // 运行时描述符的 behavior 由工厂自述（权威来源），等价于 schema 2 的严格语义。
            schema = 2,
            behavior = descriptor.behavior(),
        )

        fun parse(json: JSONObject): KernelManifest {
            val id = json.optString("id").trim()
            require(ID_PATTERN.matches(id)) { "内核 id 非法：$id" }
            val entryClass = json.optString("entryClass").trim()
            val versionCode = json.optLong("versionCode", 0L)
            require(versionCode > 0L) { "内核 versionCode 必须大于 0" }
            val apiVersion = json.optInt("apiVersion", 0)
            require(apiVersion > 0) { "内核 apiVersion 缺失" }
            val schema = json.optInt("schema", 1)
            val minSdk = json.optInt("minSdk", 19).coerceAtLeast(19)
            val abis = json.optJSONArray("abis").toStringList()
            val capabilities = json.optJSONArray("capabilities").toStringList()
            val behaviorObj = json.optJSONObject("behavior")
            // schema >= 2：严格模式，behavior 全按声明读取，缺省取中性值，不查 id。
            // schema <= 1：兼容模式，保留按已知内核 id 推断的历史映射。
            val behavior = if (schema >= 2) {
                behaviorFromDeclared(behaviorObj)
            } else {
                legacyBehaviorById(id, behaviorObj)
            }
            return KernelManifest(
                id = id,
                name = json.optString("name", id).ifBlank { id },
                versionName = json.optString("versionName", versionCode.toString()),
                versionCode = versionCode,
                apiVersion = apiVersion,
                minSdk = minSdk,
                abis = abis,
                entryClass = entryClass,
                vendor = json.optString("vendor"),
                capabilities = capabilities,
                sizeBytes = json.optLong("sizeBytes", 0L),
                sha256 = json.optString("sha256").lowercase(),
                description = json.optString("description"),
                url = json.optString("url").takeIf { it.isNotBlank() },
                schema = schema,
                behavior = behavior,
            )
        }

        /**
         * 旧格式（schema <= 1）的兼容映射。
         *
         * 这里是**唯一**允许按内核 id 推断 behavior 的地方；推断值必须与对应
         * 内置工厂 `descriptor()` 的声明保持一致（见各 `*KernelFactory`）。
         * 已安装的 schema 1 包全部走这条路径，行为与历史版本逐字节相同。
         */
        private fun legacyBehaviorById(id: String, behaviorObj: JSONObject?): PlayerKernelBehavior {
            val defaultConcurrent = id != "mpv"
            val legacyDirectStream = id == "exo" || id == "media3" || id == "ijk" ||
                (id == "system" && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M)
            val legacyInstantFrame = id != "mpv"
            val legacyHeartbeat = id != "exo" && id != "media3"
            val legacyDualSeamless = id == "system" || id == "ijk"
            val legacySeamless = when {
                id == "exo" || id == "media3" || id == "mpv" -> PlayerSeamlessMode.NATIVE
                id == "system" || id == "ijk" -> PlayerSeamlessMode.HOST_DUAL
                else -> PlayerSeamlessMode.UNSPECIFIED
            }
            val seamlessRaw = behaviorObj?.optString("seamless").orEmpty()
            return PlayerKernelBehavior.builder()
                .usesFactEvents(behaviorObj?.optBoolean("usesFactEvents", false) ?: false)
                .reportsFirstFrame(behaviorObj?.optBoolean("reportsFirstFrame", true) ?: true)
                .reportsBuffering(behaviorObj?.optBoolean("reportsBuffering", true) ?: true)
                .requiresSurfaceBeforePrepare(
                    behaviorObj?.optBoolean("requiresSurfaceBeforePrepare", id == "mpv") ?: (id == "mpv"),
                )
                .supportsConcurrentInstances(
                    behaviorObj?.optBoolean("supportsConcurrentInstances", defaultConcurrent)
                        ?: defaultConcurrent,
                )
                .seekBeforePrepare(behaviorObj?.optBoolean("seekBeforePrepare", true) ?: true)
                .selfManagedAudioFocus(behaviorObj?.optBoolean("selfManagedAudioFocus", true) ?: true)
                .selfManagedWakeLock(behaviorObj?.optBoolean("selfManagedWakeLock", true) ?: true)
                .emitsEndedOnStop(behaviorObj?.optBoolean("emitsEndedOnStop", false) ?: false)
                .supportsDirectStreamProvider(
                    behaviorObj?.optBoolean("supportsDirectStreamProvider", legacyDirectStream)
                        ?: legacyDirectStream,
                )
                .instantNativeFrame(
                    behaviorObj?.optBoolean("instantNativeFrame", legacyInstantFrame)
                        ?: legacyInstantFrame,
                )
                .needsFrameHeartbeat(
                    behaviorObj?.optBoolean("needsFrameHeartbeat", legacyHeartbeat)
                        ?: legacyHeartbeat,
                )
                .legacyHostDualSeamless(
                    behaviorObj?.optBoolean("legacyHostDualSeamless", legacyDualSeamless)
                        ?: legacyDualSeamless,
                )
                .seamlessMode(seamlessModeOf(seamlessRaw, legacySeamless))
                .build()
        }

        /**
         * 新格式（schema >= 2）：每个字段只认声明值，缺省 = [PlayerKernelBehavior]
         * builder 的中性默认（与工厂完全不声明时的语义一致），全程不读 id。
         */
        private fun behaviorFromDeclared(behaviorObj: JSONObject?): PlayerKernelBehavior {
            val declared = behaviorObj
            return PlayerKernelBehavior.builder()
                .usesFactEvents(declared?.optBoolean("usesFactEvents", false) ?: false)
                .reportsFirstFrame(declared?.optBoolean("reportsFirstFrame", true) ?: true)
                .reportsBuffering(declared?.optBoolean("reportsBuffering", true) ?: true)
                .requiresSurfaceBeforePrepare(
                    declared?.optBoolean("requiresSurfaceBeforePrepare", false) ?: false,
                )
                .supportsConcurrentInstances(
                    declared?.optBoolean("supportsConcurrentInstances", true) ?: true,
                )
                .seekBeforePrepare(declared?.optBoolean("seekBeforePrepare", true) ?: true)
                .selfManagedAudioFocus(declared?.optBoolean("selfManagedAudioFocus", true) ?: true)
                .selfManagedWakeLock(declared?.optBoolean("selfManagedWakeLock", true) ?: true)
                .emitsEndedOnStop(declared?.optBoolean("emitsEndedOnStop", false) ?: false)
                .supportsDirectStreamProvider(
                    declared?.optBoolean("supportsDirectStreamProvider", false) ?: false,
                )
                .instantNativeFrame(declared?.optBoolean("instantNativeFrame", false) ?: false)
                .needsFrameHeartbeat(declared?.optBoolean("needsFrameHeartbeat", false) ?: false)
                .legacyHostDualSeamless(
                    declared?.optBoolean("legacyHostDualSeamless", false) ?: false,
                )
                .seamlessMode(
                    seamlessModeOf(declared?.optString("seamless").orEmpty(), PlayerSeamlessMode.UNSPECIFIED),
                )
                .build()
        }

        private fun seamlessModeOf(raw: String, fallback: PlayerSeamlessMode): PlayerSeamlessMode = when (raw) {
            "none" -> PlayerSeamlessMode.NONE
            "native" -> PlayerSeamlessMode.NATIVE
            "host_dual" -> PlayerSeamlessMode.HOST_DUAL
            else -> fallback
        }

        /** 把 behavior 序列化回 kernel.json，保证安装 / 目录导出的 round-trip 不丢声明。 */
        private fun behaviorToJson(behavior: PlayerKernelBehavior): JSONObject = JSONObject()
            .put("usesFactEvents", behavior.usesFactEvents())
            .put("reportsFirstFrame", behavior.reportsFirstFrame())
            .put("reportsBuffering", behavior.reportsBuffering())
            .put("requiresSurfaceBeforePrepare", behavior.requiresSurfaceBeforePrepare())
            .put("supportsConcurrentInstances", behavior.supportsConcurrentInstances())
            .put("seekBeforePrepare", behavior.seekBeforePrepare())
            .put("selfManagedAudioFocus", behavior.selfManagedAudioFocus())
            .put("selfManagedWakeLock", behavior.selfManagedWakeLock())
            .put("emitsEndedOnStop", behavior.emitsEndedOnStop())
            .put("supportsDirectStreamProvider", behavior.supportsDirectStreamProvider())
            .put("instantNativeFrame", behavior.instantNativeFrame())
            .put("needsFrameHeartbeat", behavior.needsFrameHeartbeat())
            .put("legacyHostDualSeamless", behavior.legacyHostDualSeamless())
            .apply {
                when (behavior.seamlessMode()) {
                    PlayerSeamlessMode.NATIVE -> put("seamless", "native")
                    PlayerSeamlessMode.HOST_DUAL -> put("seamless", "host_dual")
                    PlayerSeamlessMode.NONE -> put("seamless", "none")
                    PlayerSeamlessMode.UNSPECIFIED -> Unit
                }
            }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            val values = ArrayList<String>(length())
            for (index in 0 until length()) {
                val value = optString(index).trim()
                if (value.isNotEmpty()) values += value
            }
            return values
        }
    }
}

data class KernelCatalog(
    val schema: Int,
    val updatedAt: String,
    val kernels: List<KernelManifest>,
) {
    companion object {
        fun parse(text: String): KernelCatalog {
            val trimmed = text.trim()
            if (trimmed.startsWith("[")) {
                return KernelCatalog(1, "", JSONArray(trimmed).toManifests())
            }
            val root = JSONObject(trimmed)
            val array = root.optJSONArray("kernels") ?: JSONArray()
            return KernelCatalog(
                schema = root.optInt("schema", 1),
                updatedAt = root.optString("updatedAt"),
                kernels = array.toManifests(),
            )
        }

        private fun JSONArray.toManifests(): List<KernelManifest> {
            val result = ArrayList<KernelManifest>(length())
            for (index in 0 until length()) {
                val item = optJSONObject(index) ?: continue
                runCatching { KernelManifest.parse(item) }.getOrNull()?.let(result::add)
            }
            return result
        }
    }
}

data class KernelInstallation(
    val manifest: KernelManifest,
    val directory: File,
    val artifact: File,
    val installedAt: Long,
)

data class CompatibilityResult(
    val compatible: Boolean,
    val reasonCode: String? = null,
    val reason: String? = null,
)

/**
 * 设置页 / 播放器看到的一行内核。
 *
 * [installed] 表示**本机现在就能起播**：内置内核，或已经安装且兼容的动态内核。
 * [downloadUrl] 非空且 [updateAvailable] / [canInstall] 为真时，表示目录里还有
 * 可以下载的版本；页面不应该把“只有下载地址、还没装”的内核放进播放选择器。
 *
 * 内置 id（exo / system）也允许被更高版本的动态插件覆盖：
 * [builtIn] 表示当前生效的是编译期代码，[hasBuiltIn] 表示这个 id 始终有内置兜底，
 * [canUninstall] 只对“动态安装的那一份”为真，卸载后自动回到内置。
 */
data class KernelOption(
    val descriptor: PlayerKernelDescriptor,
    val installed: Boolean,
    val builtIn: Boolean,
    val compatible: Boolean,
    val incompatibility: String?,
    val downloadUrl: String?,
    val sha256: String?,
    val sizeBytes: Long,
    val description: String,
    val updateAvailable: Boolean = false,
    val hasBuiltIn: Boolean = false,
    val canUninstall: Boolean = false,
    val canInstall: Boolean = false,
    val installedVersionName: String = descriptor.versionName().orEmpty(),
    val installedVersionCode: Long = descriptor.versionCode(),
    val latestVersionName: String = descriptor.versionName().orEmpty(),
    val latestVersionCode: Long = descriptor.versionCode(),
    val pluginFailed: Boolean = false,
) {
    val id: String get() = descriptor.id()
    val label: String get() = descriptor.displayName()
    val version: String get() = descriptor.versionName().orEmpty()

    /** 管理页右侧的状态文案；选择器不用它，避免把“可更新”带进播放选择。 */
    val managementState: String
        get() = when {
            !compatible -> "不支持"
            pluginFailed -> "插件异常"
            updateAvailable -> "可更新"
            installed && builtIn -> "内置"
            installed && hasBuiltIn -> "插件版"
            installed -> "已安装"
            canInstall -> "可安装"
            else -> "未安装"
        }
}

class KernelLoadException(
    val canonicalCode: String,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
