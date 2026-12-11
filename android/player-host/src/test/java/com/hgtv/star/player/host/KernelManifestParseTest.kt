// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import com.hgtv.star.player.api.PlayerSeamlessMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-02：manifest behavior 的解析契约。
 *
 * * schema <= 1（现行包）：按已知内核 id 推断缺省值——逐字段钉死，改这里
 *   等于改全部已安装包的兼容行为。
 * * schema >= 2（新格式）：behavior 全按声明读取，缺省 = builder 中性默认，
 *   **绝不查 id**——用一个未知内核 id（`vlc`）证明推断分支对新格式失效。
 */
class KernelManifestParseTest {

    private fun manifestJson(id: String, schema: Int?, behavior: JSONObject?): JSONObject {
        val json = JSONObject()
            .put("id", id)
            .put("versionCode", 1L)
            .put("apiVersion", 1)
            .put("entryClass", "com.example.Factory")
        schema?.let { json.put("schema", it) }
        behavior?.let { json.put("behavior", it) }
        return json
    }

    private fun parse(id: String, schema: Int? = null, behavior: JSONObject? = null): KernelManifest {
        val json = manifestJson(id, schema, behavior)
        return KernelManifest.parse(json)
    }

    // ---------- schema 1：现行包，id 推断必须保持历史行为 ----------

    @Test
    fun legacyManifest_exoKeepsInferredDefaults() {
        val manifest = parse(id = "exo", behavior = JSONObject().put("seamless", "native"))
        assertTrue(manifest.behavior.supportsDirectStreamProvider())
        assertTrue(manifest.behavior.instantNativeFrame())
        assertFalse(manifest.behavior.needsFrameHeartbeat())
        assertFalse(manifest.behavior.legacyHostDualSeamless())
        assertEquals(PlayerSeamlessMode.NATIVE, manifest.behavior.seamlessMode())
        assertTrue(manifest.behavior.supportsConcurrentInstances())
    }

    @Test
    fun legacyManifest_mpvKeepsInferredDefaults() {
        val manifest = parse(id = "mpv", behavior = JSONObject().put("seamless", "native"))
        // mpv 的三个特殊值全部来自 id 推断（工厂真值的镜像）。
        assertFalse(manifest.behavior.supportsConcurrentInstances())
        assertFalse(manifest.behavior.instantNativeFrame())
        assertTrue(manifest.behavior.needsFrameHeartbeat())
        assertEquals(PlayerSeamlessMode.NATIVE, manifest.behavior.seamlessMode())
    }

    @Test
    fun legacyManifest_ijkKeepsInferredDefaults() {
        val manifest = parse(id = "ijk", behavior = JSONObject().put("seamless", "host_dual"))
        assertTrue(manifest.behavior.supportsDirectStreamProvider())
        assertTrue(manifest.behavior.needsFrameHeartbeat())
        assertTrue(manifest.behavior.legacyHostDualSeamless())
        assertEquals(PlayerSeamlessMode.HOST_DUAL, manifest.behavior.seamlessMode())
    }

    @Test
    fun legacyManifest_withoutBehaviorStillInfersById() {
        // 很老的包：连 behavior 段都没有，推断必须照常工作。
        val manifest = parse(id = "mpv")
        assertFalse(manifest.behavior.supportsConcurrentInstances())
        assertEquals(PlayerSeamlessMode.NATIVE, manifest.behavior.seamlessMode())
    }

    @Test
    fun legacyManifest_unknownIdStaysUnspecified() {
        val manifest = parse(id = "legacy-vlc")
        assertEquals(PlayerSeamlessMode.UNSPECIFIED, manifest.behavior.seamlessMode())
        assertFalse(manifest.behavior.supportsDirectStreamProvider())
    }

    // ---------- schema 2：严格模式，声明优先，零 id 查询 ----------

    @Test
    fun strictManifest_unknownIdGetsNeutralDefaults() {
        // 新内核 id 不需要宿主加任何分支：缺省全部取中性值。
        val manifest = parse(id = "vlc", schema = 2, behavior = JSONObject().put("seamless", "native"))
        assertFalse(manifest.behavior.supportsDirectStreamProvider())
        assertTrue(manifest.behavior.supportsConcurrentInstances())
        // 中性缺省 = builder 默认：instantNativeFrame=false、heartbeat=false、dual=false。
        assertFalse(manifest.behavior.instantNativeFrame())
        assertFalse(manifest.behavior.needsFrameHeartbeat())
        assertFalse(manifest.behavior.legacyHostDualSeamless())
        assertEquals(PlayerSeamlessMode.NATIVE, manifest.behavior.seamlessMode())
    }

    @Test
    fun strictManifest_declaredFieldsWinOverAnyLegacyInference() {
        // 同样叫 "mpv"，schema 2 声明 concurrent=true：声明优先，不再被 id 推断覆盖。
        val manifest = parse(
            id = "mpv",
            schema = 2,
            behavior = JSONObject()
                .put("seamless", "native")
                .put("supportsConcurrentInstances", true),
        )
        assertTrue(manifest.behavior.supportsConcurrentInstances())
        // 未声明字段仍取中性值，而不是 mpv 的 id 推断值。
        assertTrue(manifest.behavior.needsFrameHeartbeat() == false)
        assertFalse(manifest.behavior.instantNativeFrame())
    }

    @Test
    fun strictManifest_declaresAllKernelQuirks() {
        val manifest = parse(
            id = "mpv",
            schema = 2,
            behavior = JSONObject()
                .put("seamless", "native")
                .put("supportsConcurrentInstances", false)
                .put("supportsDirectStreamProvider", false)
                .put("instantNativeFrame", false)
                .put("needsFrameHeartbeat", true)
                .put("legacyHostDualSeamless", false),
        )
        assertFalse(manifest.behavior.supportsConcurrentInstances())
        assertFalse(manifest.behavior.supportsDirectStreamProvider())
        assertFalse(manifest.behavior.instantNativeFrame())
        assertTrue(manifest.behavior.needsFrameHeartbeat())
        assertEquals(PlayerSeamlessMode.NATIVE, manifest.behavior.seamlessMode())
        assertEquals(2, manifest.schema)
    }

    @Test
    fun strictManifest_omittedBehaviorGetsFullNeutral() {
        val manifest = parse(id = "vlc", schema = 2)
        assertEquals(PlayerSeamlessMode.UNSPECIFIED, manifest.behavior.seamlessMode())
        assertFalse(manifest.behavior.supportsDirectStreamProvider())
        assertTrue(manifest.behavior.supportsConcurrentInstances())
        assertTrue(manifest.behavior.reportsFirstFrame())
        assertFalse(manifest.behavior.usesFactEvents())
    }

    // ---------- round-trip：安装 / 目录导出不丢声明 ----------

    @Test
    fun toJsonThenParse_roundTripsSchemaAndBehavior() {
        val original = parse(
            id = "mpv",
            schema = 2,
            behavior = JSONObject()
                .put("seamless", "native")
                .put("supportsConcurrentInstances", false)
                .put("needsFrameHeartbeat", true),
        )
        val reparsed = KernelManifest.parse(JSONObject(original.toJson().toString()))
        assertEquals(2, reparsed.schema)
        assertFalse(reparsed.behavior.supportsConcurrentInstances())
        assertTrue(reparsed.behavior.needsFrameHeartbeat())
        assertEquals(PlayerSeamlessMode.NATIVE, reparsed.behavior.seamlessMode())
    }
}
