// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import com.hgtv.star.content.api.PlatformSettingAction
import com.hgtv.star.content.api.PlatformSettingGroup
import com.hgtv.star.content.api.PlatformSettingResult
import com.hgtv.star.content.api.PlatformSettingsProvider
import com.hgtv.star.core.Series
import com.hgtv.star.shared.data.DeviceIdSettings
import com.hgtv.star.shared.data.Library
import com.hgtv.star.shared.feature.settings.SettingRowSpec

/** 挂载项唯一坐标；通过命名空间避免宿主或不同插件之间的 id 冲突。 */
data class MountedSettingKey(
    val sourceId: String,
    val itemId: String,
)

/** TV 与手机端共享的设置交互意图。 */
sealed interface SettingIntent {
    data class Switch(val checked: Boolean) : SettingIntent
    data class Choice(val index: Int, val optionId: String = "", val label: String = "") : SettingIntent
    data class Slider(val value: Float) : SettingIntent
    data object Action : SettingIntent
    data class SubmitInput(val text: String) : SettingIntent
}

/** 由协调器产出、交给当前宿主形态（TV / Phone）执行的一次性副作用。 */
sealed interface SettingUiEffect {
    data class Toast(val message: String) : SettingUiEffect
    data class Invalidate(val scopes: Set<String>) : SettingUiEffect
    data class OpenDeviceIdSettings(val specId: String, val sourceId: String) : SettingUiEffect
    data class RequestTextInput(
        val specId: String,
        val sourceId: String,
        val itemId: String,
        val title: String,
        val message: String,
        val hint: String,
    ) : SettingUiEffect
}

data class SettingDispatchOutcome(
    val applied: Boolean,
    val page: String,
    val groups: List<PlatformSettingGroupSpec>,
    val updatedSpec: SettingRowSpec?,
    val effects: List<SettingUiEffect>,
)

/** 协调器对插件读写后端的抽象，便于 JVM 单元测试隔离替换。 */
interface PluginSettingsBackend {
    fun activeSourceId(): String
    fun groups(page: String, sourceId: String): List<PlatformSettingGroupSpec>
    fun applySetting(sourceId: String, action: PlatformSettingAction): PlatformSettingResult
    fun observeSettings(sourceId: String, observer: PlatformSettingsProvider.Observer?) {}
}

/** 宿主遗留状态桥接结果（用于红果旧版 `Library` 字段的平滑过渡）。 */
data class BridgeDispatchResult(
    val applied: Boolean,
    val message: String = "",
    val invalidations: Set<String> = emptySet(),
    val effects: List<SettingUiEffect> = emptyList(),
)

interface HostSettingsBridge {
    fun hydrate(sourceId: String, spec: SettingRowSpec): SettingRowSpec = spec
    fun dispatch(
        sourceId: String,
        itemId: String,
        specId: String,
        intent: SettingIntent,
    ): BridgeDispatchResult? = null
}

/**
 * 插件设置挂载的唯一协调器。
 *
 * TV 端与手机端共用同一套命名空间包装、状态同步、动作派发、校验回滚与失效联动，
 * 彻底消除双端各自 `when (spec.id)` 硬编码导致的不一致和漏接问题。
 */
class PlatformSettingsCoordinator(
    private val backend: PluginSettingsBackend = ContentServiceSettingsBackend,
    private val bridge: HostSettingsBridge? = null,
) {
    fun groupsFor(
        page: String = PlatformSettingGroup.PAGE_CONTENT,
        sourceId: String = backend.activeSourceId(),
    ): List<PlatformSettingGroupSpec> {
        if (sourceId.isBlank()) return emptyList()
        return backend.groups(page, sourceId).map { group ->
            val effectiveSourceId = group.sourceId.ifBlank { sourceId }
            val hydrated = group.specs.map { rawSpec ->
                val synced = bridge?.hydrate(effectiveSourceId, rawSpec) ?: rawSpec
                synced.withId(encodeKey(effectiveSourceId, rawSpec.id))
            }
            group.copy(sourceId = effectiveSourceId, specs = hydrated)
        }
    }

    fun flatSpecsFor(
        page: String = PlatformSettingGroup.PAGE_CONTENT,
        sourceId: String = backend.activeSourceId(),
    ): List<SettingRowSpec> = groupsFor(page, sourceId).flatMap { group ->
        buildList {
            if (group.title.isNotBlank()) add(SettingRowSpec.Section(group.title))
            addAll(group.specs)
        }
    }

    fun dispatch(
        specId: String,
        intent: SettingIntent,
        page: String = PlatformSettingGroup.PAGE_CONTENT,
    ): SettingDispatchOutcome {
        val key = decodeKey(specId) ?: return SettingDispatchOutcome(
            applied = false,
            page = page,
            groups = emptyList(),
            updatedSpec = null,
            effects = listOf(SettingUiEffect.Toast("无效的设置项标识")),
        )
        val currentGroups = groupsFor(page, key.sourceId)
        val currentSpec = findSpec(currentGroups, specId)

        val bridged = bridge?.dispatch(key.sourceId, key.itemId, specId, intent)
        if (bridged != null) {
            val refreshed = groupsFor(page, key.sourceId)
            val effects = buildList {
                if (bridged.message.isNotBlank()) add(SettingUiEffect.Toast(bridged.message))
                if (bridged.invalidations.isNotEmpty()) add(SettingUiEffect.Invalidate(bridged.invalidations))
                addAll(bridged.effects)
            }
            return SettingDispatchOutcome(
                applied = bridged.applied,
                page = page,
                groups = refreshed,
                updatedSpec = findSpec(refreshed, specId),
                effects = effects,
            )
        }

        val action = toPluginAction(key.itemId, currentSpec, intent)
            ?: return SettingDispatchOutcome(
                applied = false,
                page = page,
                groups = currentGroups,
                updatedSpec = currentSpec,
                effects = emptyList(),
            )
        val result = backend.applySetting(key.sourceId, action)
        val refreshed = if (result.shouldRefreshSettings() || !result.isApplied) {
            groupsFor(page, key.sourceId)
        } else {
            currentGroups
        }
        val effects = buildEffects(specId, key, result)
        return SettingDispatchOutcome(
            applied = result.isSupported && result.isApplied,
            page = page,
            groups = refreshed,
            updatedSpec = findSpec(refreshed, specId),
            effects = effects,
        )
    }

    private fun buildEffects(
        specId: String,
        key: MountedSettingKey,
        result: PlatformSettingResult,
    ): List<SettingUiEffect> = buildList {
        if (!result.isSupported) {
            add(SettingUiEffect.Toast("当前内容插件不支持该设置项"))
            return@buildList
        }
        if (result.message.isNotBlank()) {
            add(SettingUiEffect.Toast(result.message))
        }
        if (result.invalidations.isNotEmpty()) {
            add(SettingUiEffect.Invalidate(result.invalidations))
        }
        when (result.interactionType) {
            PlatformSettingResult.INTERACT_HOST_ACTION -> {
                if (result.interactionTarget == "platform.deviceId") {
                    add(SettingUiEffect.OpenDeviceIdSettings(specId, key.sourceId))
                }
            }
            PlatformSettingResult.INTERACT_TEXT_INPUT -> {
                add(
                    SettingUiEffect.RequestTextInput(
                        specId = specId,
                        sourceId = key.sourceId,
                        itemId = result.interactionTarget.ifBlank { key.itemId },
                        title = result.interactionTitle.ifBlank { "输入设置" },
                        message = result.interactionMessage,
                        hint = result.interactionHint,
                    ),
                )
            }
        }
    }

    private fun toPluginAction(
        itemId: String,
        spec: SettingRowSpec?,
        intent: SettingIntent,
    ): PlatformSettingAction? = when (intent) {
        is SettingIntent.Switch -> PlatformSettingAction.switchToggle(itemId, intent.checked)
        is SettingIntent.Choice -> {
            val choiceSpec = spec as? SettingRowSpec.Choice
            val optionId = intent.optionId.ifBlank {
                choiceSpec?.optionIds?.getOrNull(intent.index)
                    ?: choiceSpec?.options?.getOrNull(intent.index)
                    ?: intent.label
            }
            PlatformSettingAction.choiceSelect(itemId, optionId, intent.index)
        }
        is SettingIntent.Slider -> PlatformSettingAction.sliderChange(itemId, intent.value)
        SettingIntent.Action -> PlatformSettingAction.triggerAction(itemId)
        is SettingIntent.SubmitInput -> PlatformSettingAction.submitInput(itemId, intent.text)
    }

    private fun findSpec(groups: List<PlatformSettingGroupSpec>, specId: String): SettingRowSpec? =
        groups.asSequence().flatMap { it.specs.asSequence() }.firstOrNull { it.id == specId }

    companion object {
        private const val KEY_PREFIX = "plugin:"

        fun encodeKey(sourceId: String, itemId: String): String =
            "$KEY_PREFIX${sourceId.trim()}:${itemId.trim()}"

        fun isMountedKey(specId: String): Boolean = specId.startsWith(KEY_PREFIX)

        fun decodeKey(specId: String): MountedSettingKey? {
            if (!specId.startsWith(KEY_PREFIX)) return null
            val rest = specId.removePrefix(KEY_PREFIX)
            val split = rest.indexOf(':')
            if (split <= 0 || split >= rest.lastIndex) return null
            val sourceId = rest.substring(0, split).trim()
            val itemId = rest.substring(split + 1).trim()
            if (sourceId.isEmpty() || itemId.isEmpty()) return null
            return MountedSettingKey(sourceId, itemId)
        }

        fun forLibrary(library: Library): PlatformSettingsCoordinator =
            PlatformSettingsCoordinator(
                backend = ContentServiceSettingsBackend,
                bridge = LibraryHostSettingsBridge(library),
            )
    }
}

private object ContentServiceSettingsBackend : PluginSettingsBackend {
    override fun activeSourceId(): String = ContentService.activeSourceId()

    override fun groups(page: String, sourceId: String): List<PlatformSettingGroupSpec> =
        ContentService.platformSettingGroups(page, sourceId)

    override fun applySetting(sourceId: String, action: PlatformSettingAction): PlatformSettingResult =
        ContentService.applySetting(sourceId, action)

    override fun observeSettings(sourceId: String, observer: PlatformSettingsProvider.Observer?) {
        ContentService.observePlatformSettings(sourceId, observer)
    }
}

/**
 * 过渡期桥接：红果历史设置（推荐偏好、设备 ID）目前仍落在宿主 [Library] 与备份体系中，
 * 这里统一收口两端读取与修改，避免 TV / 手机页面各自写一套。
 */
internal class LibraryHostSettingsBridge(
    private val library: Library,
) : HostSettingsBridge {

    override fun hydrate(sourceId: String, spec: SettingRowSpec): SettingRowSpec {
        // 仅声明 SESSION 能力的平台（宿主代管设备 / 凭据）走宿主侧 Library 桥接；
        // 其他平台的设置由插件自持，不经过这里。
        if (!com.hgtv.star.shared.content.ContentService.supports(
                sourceId, com.hgtv.star.content.api.PlatformCapabilities.SESSION,
            )
        ) return spec
        return when (spec) {
            is SettingRowSpec.Switch -> when (spec.id) {
                "recommend.horizontal" -> spec.copy(checked = library.recommendHorizontalOnly)
                else -> if (spec.id.startsWith("recommend.genre.")) {
                    val genreId = spec.id.removePrefix("recommend.genre.")
                    spec.copy(checked = library.recommendGenreEnabled(genreId))
                } else {
                    spec
                }
            }
            is SettingRowSpec.Choice -> if (spec.id == "recommend.audience") {
                val gender = library.recommendGender
                val label = when (gender) {
                    "male" -> "男频"
                    "female" -> "女频"
                    "" -> "全部"
                    else -> "已限受众"
                }
                spec.copy(value = label, selectedId = gender)
            } else {
                spec
            }
            is SettingRowSpec.Action -> if (spec.id == "platform.deviceId") {
                val current = DeviceIdSettings.current(library).ifBlank { "未设置" }
                spec.copy(subtitle = current)
            } else {
                spec
            }
            else -> spec
        }
    }

    override fun dispatch(
        sourceId: String,
        itemId: String,
        specId: String,
        intent: SettingIntent,
    ): BridgeDispatchResult? {
        if (!com.hgtv.star.shared.content.ContentService.supports(
                sourceId, com.hgtv.star.content.api.PlatformCapabilities.SESSION,
            )
        ) return null
        return when {
            itemId == "recommend.horizontal" && intent is SettingIntent.Switch -> {
                library.recommendHorizontalOnly = intent.checked
                BridgeDispatchResult(
                    applied = true,
                    message = if (intent.checked) "已开启：推荐页切换为横屏推荐流" else "已关闭：推荐页恢复默认推荐流",
                    invalidations = setOf(PlatformSettingResult.INVALIDATE_RECOMMEND),
                )
            }
            itemId == "recommend.audience" && intent is SettingIntent.Choice -> {
                val resolved = when (intent.optionId) {
                    "", "male", "female" -> intent.optionId
                    else -> when (intent.label) {
                        "男频" -> "male"
                        "女频" -> "female"
                        else -> ""
                    }
                }
                if (library.recommendGender == resolved) {
                    return BridgeDispatchResult(applied = true)
                }
                library.recommendGender = resolved
                BridgeDispatchResult(
                    applied = true,
                    message = "推荐范围已更新，下次进推荐生效",
                    invalidations = setOf(PlatformSettingResult.INVALIDATE_RECOMMEND),
                )
            }
            itemId.startsWith("recommend.genre.") && intent is SettingIntent.Switch -> {
                val genreId = itemId.removePrefix("recommend.genre.")
                if (!intent.checked &&
                    library.recommendGenreOff.size + 1 >= uiContent.recommendTabs().mapNotNull { it.genre.takeIf(String::isNotBlank) }.distinct().size
                ) {
                    return BridgeDispatchResult(
                        applied = false,
                        message = "至少保留一个推荐大类",
                    )
                }
                library.setRecommendGenre(genreId, intent.checked)
                BridgeDispatchResult(
                    applied = true,
                    message = "推荐范围已更新，下次进推荐生效",
                    invalidations = setOf(PlatformSettingResult.INVALIDATE_RECOMMEND),
                )
            }
            itemId == "platform.deviceId" && intent is SettingIntent.Action -> {
                BridgeDispatchResult(
                    applied = true,
                    effects = listOf(SettingUiEffect.OpenDeviceIdSettings(specId, sourceId)),
                )
            }
            else -> null
        }
    }
}

private fun SettingRowSpec.withId(newId: String): SettingRowSpec = when (this) {
    is SettingRowSpec.Section -> this
    is SettingRowSpec.Choice -> copy(id = newId)
    is SettingRowSpec.Switch -> copy(id = newId)
    is SettingRowSpec.Slider -> copy(id = newId)
    is SettingRowSpec.Action -> copy(id = newId)
    is SettingRowSpec.Hint -> copy(id = newId)
    is SettingRowSpec.ThemeGrid -> copy(id = newId)
}
