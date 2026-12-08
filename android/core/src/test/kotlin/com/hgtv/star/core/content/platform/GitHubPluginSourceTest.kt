// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.content.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubPluginSourceTest {
    private val expectedCatalog =
        "https://gh-proxy.org/https://github.com/pan8664716/HGTV-content-plugins/releases/latest/download/content-plugins.json"

    @Test
    fun parsesProjectUrlsAndShorthand() {
        val inputs = listOf(
            "https://github.com/pan8664716/HGTV-content-plugins",
            "https://github.com/pan8664716/HGTV-content-plugins/",
            "https://github.com/pan8664716/HGTV-content-plugins.git",
            "http://github.com/pan8664716/HGTV-content-plugins",
            "https://www.github.com/pan8664716/HGTV-content-plugins/releases/latest",
            "github.com/pan8664716/HGTV-content-plugins",
            "pan8664716/HGTV-content-plugins",
            "https://gh-proxy.org/https://github.com/pan8664716/HGTV-content-plugins",
            expectedCatalog,
        )
        inputs.forEach { raw ->
            val parsed = GitHubPluginSources.parse(raw)
            assertNotNull("Expected valid parse for $raw", parsed)
            assertEquals("pan8664716/HGTV-content-plugins", parsed?.slug)
            assertEquals(expectedCatalog, parsed?.catalogUrl)
        }
    }

    @Test
    fun rejectsNonGitHubOrIncompleteInputs() {
        val invalid = listOf(
            "",
            "   ",
            "HGTV-content-plugins",
            "https://github.com/pan8664716",
            "https://gitlab.com/pan8664716/HGTV-content-plugins",
            "https://github.com/settings/profile",
            "a/b/c",
            "https://github.com/owner/repo with space",
        )
        invalid.forEach { raw ->
            assertNull("Expected null for $raw", GitHubPluginSources.parse(raw))
        }
    }

    @Test
    fun acceleratesBareGitHubAssetUrls() {
        val bare = "https://github.com/a/b/releases/download/v1/plugin.hgtvc"
        val proxied = "https://gh-proxy.org/$bare"
        assertEquals(proxied, GitHubPluginSources.accelerateAssetUrl(bare))
        assertEquals(proxied, GitHubPluginSources.accelerateAssetUrl(proxied))
        assertEquals("https://cdn.example.com/plugin.hgtvc", GitHubPluginSources.accelerateAssetUrl("https://cdn.example.com/plugin.hgtvc"))
    }
}
