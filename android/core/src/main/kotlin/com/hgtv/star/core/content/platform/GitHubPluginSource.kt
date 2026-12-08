// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.content.platform

import java.net.URI

/** 解析后的 GitHub 内容插件仓库源。 */
data class GitHubPluginSource(
    val owner: String,
    val repo: String,
    val projectUrl: String,
    val catalogUrl: String,
) {
    val slug: String get() = "$owner/$repo"
}

/**
 * GitHub 插件仓库地址解析与 gh-proxy 加速拼装。
 *
 * 用户只需填写 GitHub 项目地址（如 `https://github.com/owner/repo`、
 * `github.com/owner/repo` 或 `owner/repo`），统一归一为最新 Release 的
 * `gh-proxy.org` 加速目录地址 `content-plugins.json`。
 */
object GitHubPluginSources {
    const val MIRROR = "https://gh-proxy.org/"
    const val CATALOG_ASSET = "content-plugins.json"

    private val SEGMENT = Regex("^[A-Za-z0-9._-]+$")
    private val RESERVED_OWNERS = setOf(
        "about", "explore", "features", "issues", "login", "marketplace",
        "notifications", "orgs", "pulls", "search", "settings", "signup",
        "sponsors", "topics",
    )

    fun parse(raw: String): GitHubPluginSource? {
        var text = raw.trim()
        if (text.isEmpty() || text.any { it.isISOControl() || it.isWhitespace() }) return null
        text = unwrapMirror(text)
        if (text.isEmpty()) return null

        val pair = if (text.contains("://") ||
            text.startsWith("github.com/", ignoreCase = true) ||
            text.startsWith("www.github.com/", ignoreCase = true)
        ) {
            parseUrl(text)
        } else {
            parseSlug(text)
        } ?: return null

        val (owner, repo) = pair
        return GitHubPluginSource(
            owner = owner,
            repo = repo,
            projectUrl = "https://github.com/$owner/$repo",
            catalogUrl = "${MIRROR}https://github.com/$owner/$repo/releases/latest/download/$CATALOG_ASSET",
        )
    }

    /** 目录 JSON 中若直接写了 github.com 下载链接，统一切到 gh-proxy 加速。 */
    fun accelerateAssetUrl(url: String): String {
        val trimmed = url.trim()
        return if (trimmed.startsWith("https://github.com/", ignoreCase = true) ||
            trimmed.startsWith("http://github.com/", ignoreCase = true)
        ) {
            "${MIRROR}$trimmed"
        } else {
            trimmed
        }
    }

    fun displayLabel(urlOrInput: String): String =
        parse(urlOrInput)?.slug ?: urlOrInput.trim()

    private fun unwrapMirror(input: String): String {
        var current = input
        while (true) {
            val lower = current.lowercase()
            current = when {
                lower.startsWith("https://gh-proxy.org/") -> current.substring("https://gh-proxy.org/".length)
                lower.startsWith("http://gh-proxy.org/") -> current.substring("http://gh-proxy.org/".length)
                else -> return current
            }.trimStart()
        }
    }

    private fun parseUrl(raw: String): Pair<String, String>? {
        val candidate = if (raw.contains("://")) raw else "https://$raw"
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "github.com" && host != "www.github.com") return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        if (segments.size < 2) return null
        val owner = segments[0]
        val repo = segments[1].removeSuffix(".git")
        if (!isValidOwner(owner) || !isValidSegment(repo)) return null
        return owner to repo
    }

    private fun parseSlug(raw: String): Pair<String, String>? {
        if (raw.contains(':') || raw.contains('?') || raw.contains('#') || raw.contains('\\')) {
            return null
        }
        val cleaned = raw.trimEnd('/').removeSuffix(".git").trimEnd('/')
        val segments = cleaned.split('/')
        if (segments.size != 2) return null
        val owner = segments[0]
        val repo = segments[1]
        if (!isValidOwner(owner) || !isValidSegment(repo)) return null
        return owner to repo
    }

    private fun isValidOwner(value: String): Boolean =
        isValidSegment(value) && value.lowercase() !in RESERVED_OWNERS

    private fun isValidSegment(value: String): Boolean =
        value != "." && value != ".." && SEGMENT.matches(value)
}
