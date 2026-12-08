// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.huangguo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 线路发现：固定线路 + 地址发布页解析。
 *
 * 固定线路写死在客户端，不依赖任何外部页面。镜像线路来自发布页的 publish.js
 * （域名数组 + 子域数组，页面自己随机拼接）。线路不可用时换一条重试即可。
 */
final class HgLines {
    /** 固定线路（guest 浏览可用；登录需切固定线路）。 */
    static final List<String> FIXED = Arrays.asList(
            "https://huangguoai.com",
            "https://huangguoai.ai"
    );

    /** 内置发布页种子。 */
    static final List<String> PUBLISH_PAGES = Arrays.asList(
            "https://huangguoai.pages.dev/",
            "https://huang-guo.pages.dev/",
            "https://huangguo88.pages.dev/"
    );

    private static final Pattern VAR_URLS = Pattern.compile("var\\s+urls\\s*=\\s*\\[([^\\]]*)\\]");
    private static final Pattern VAR_SUBDOMAINS = Pattern.compile("var\\s+subdomains\\s*=\\s*\\[([^\\]]*)\\]");
    private static final Pattern VAR_HIGH_SPEED = Pattern.compile("var\\s+highSpeedUrls\\s*=\\s*\\[([^\\]]*)\\]");
    private static final Pattern VAR_FOREVER = Pattern.compile("var\\s+foreverUrls\\s*=\\s*\\[([^\\]]*)\\]");
    private static final Pattern QUOTED = Pattern.compile("[\"']([^\"']+)[\"']");

    private static final long PUBLISH_CACHE_TTL_MS = 10 * 60 * 1000L;
    private static final Object PUBLISH_LOCK = new Object();
    private static volatile List<String> cachedPublishLines = new ArrayList<>();
    private static volatile long cachedPublishAt = 0L;

    /** 候选线路：当前线路 → 固定线路 → 已缓存镜像（不阻塞首轮请求）。 */
    static List<String> candidates(String current) {
        List<String> result = new ArrayList<>();
        if (current != null && !current.isEmpty() && current.startsWith("https://")) result.add(current);
        for (String url : FIXED) result.add(url);
        List<String> existing = cachedPublishLines;
        if (existing != null && !existing.isEmpty()) result.addAll(existing);
        return dedup(result, 40);
    }

    /** 兜底拉取发布页镜像线路（带 10 分钟缓存，命中首条可用发布页即返回）。 */
    static List<String> discoverMirrors() {
        long now = System.currentTimeMillis();
        List<String> existing = cachedPublishLines;
        if (cachedPublishAt > 0L && now - cachedPublishAt < PUBLISH_CACHE_TTL_MS && !existing.isEmpty()) {
            return existing;
        }
        synchronized (PUBLISH_LOCK) {
            now = System.currentTimeMillis();
            if (cachedPublishAt > 0L && now - cachedPublishAt < PUBLISH_CACHE_TTL_MS && !cachedPublishLines.isEmpty()) {
                return cachedPublishLines;
            }
            List<String> fetched = new ArrayList<>();
            for (String page : PUBLISH_PAGES) {
                try {
                    HgHttp.HttpResult response = HgHttp.get(page + "publish.js", 2500);
                    if (response.status != 200) continue;
                    List<String> parsed = parsePublishScript(response.body);
                    if (!parsed.isEmpty()) {
                        fetched.addAll(parsed);
                        break;
                    }
                } catch (Exception ignored) {
                    // 发布页不可达不阻塞。
                }
            }
            cachedPublishLines = dedup(fetched, 40);
            cachedPublishAt = System.currentTimeMillis();
            return cachedPublishLines;
        }
    }

    /** 从 publish.js 文本里提取线路 URL 清单。 */
    static List<String> parsePublishScript(String script) {
        // 发布页新格式为单引号数组并带行内注释，去掉 // 注释避免引号误配；
        // 负向断言避免误伤 https://。
        String cleaned = script.replaceAll("(?m)(?<!:)//[^\\n]*", " ");
        List<String> domains = collectValues(cleaned, VAR_URLS);
        List<String> subdomains = collectValues(cleaned, VAR_SUBDOMAINS);
        List<String> highSpeed = collectValues(cleaned, VAR_HIGH_SPEED);
        List<String> forever = collectValues(cleaned, VAR_FOREVER);

        List<String> result = new ArrayList<>();
        for (String domain : domains) {
            appendUrl(result, domain);
        }
        // 最新地址 = 子域 × 裸域名 拼接；只有裸域名参与组合。
        for (String subdomain : subdomains) {
            for (String domain : domains) {
                String bare = stripSlash(domain);
                if (!isBareDomain(bare)) continue;
                appendUrl(result, subdomain + "." + bare);
            }
        }
        for (String url : highSpeed) {
            appendUrl(result, url);
        }
        for (String url : forever) {
            appendUrl(result, url);
        }
        return result;
    }

    /**
     * 提取 var xxx = [...] 数组里的原始字符串值；scheme 与子域组合交给调用方处理。
     */
    private static List<String> collectValues(String script, Pattern pattern) {
        List<String> values = new ArrayList<>();
        Matcher outer = pattern.matcher(script);
        if (outer.find()) {
            Matcher quoted = QUOTED.matcher(outer.group(1));
            while (quoted.find()) {
                String value = quoted.group(1).trim();
                if (!value.isEmpty()) values.add(value);
            }
        }
        return values;
    }

    /** 原始值转 URL：裸域名补 https，带 scheme 保留，去掉结尾斜杠并过滤非法值。 */
    private static void appendUrl(List<String> target, String value) {
        String url = value.startsWith("https://") || value.startsWith("http://")
                ? value
                : "https://" + value;
        if (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        if (url.length() > 8 && url.contains(".")) target.add(url);
    }

    /** 是否为不带 scheme 的裸域名（可参与子域组合）。 */
    private static boolean isBareDomain(String value) {
        return !value.startsWith("https://") && !value.startsWith("http://")
                && value.contains(".") && !value.contains("/");
    }

    private static String stripSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    /** 去重并截断。 */
    static List<String> dedup(List<String> input, int limit) {
        Set<String> seen = new HashSet<>();
        List<String> result = new ArrayList<>();
        for (String value : input) {
            if (value == null || value.isEmpty()) continue;
            if (seen.add(value)) {
                result.add(value);
                if (result.size() >= limit) break;
            }
        }
        return result;
    }

    private HgLines() {}
}
