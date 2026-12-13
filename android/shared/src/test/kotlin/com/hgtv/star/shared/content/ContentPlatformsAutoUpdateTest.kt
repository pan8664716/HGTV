// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import org.junit.Assert.assertEquals
import org.junit.Test

class ContentPlatformsAutoUpdateTest {
    private fun entry(id: String, versionCode: Long) = PluginEntry(
        id = id,
        name = id,
        version = "1.0.$versionCode",
        versionCode = versionCode,
        apiVersion = 1,
        minHostVersion = "1.5.0",
        url = "https://example.com/$id-$versionCode.hgtvc",
        sha256 = "",
        size = 0L,
        description = "",
    )

    @Test
    fun onlyInstalledPluginsWithHigherVersionAreSelected() {
        val catalog = listOf(
            entry("hongguo", 8),
            entry("huangguo", 3),
            entry("newplugin", 10),
            entry("up-to-date", 5),
            entry("incompatible", 9),
        )
        val installed = mapOf(
            "hongguo" to 7L,
            "up-to-date" to 5L,
            "incompatible" to 1L,
        )

        val selected = selectInstalledUpdates(catalog, installed) { it.id != "incompatible" }

        assertEquals(listOf("hongguo"), selected.map { it.id })
    }

    @Test
    fun alreadyStagedVersionIsNotDownloadedAgain() {
        val catalog = listOf(entry("hongguo", 7))

        val selected = selectInstalledUpdates(catalog, mapOf("hongguo" to 7L)) { true }

        assertEquals(emptyList<String>(), selected.map { it.id })
    }
}
