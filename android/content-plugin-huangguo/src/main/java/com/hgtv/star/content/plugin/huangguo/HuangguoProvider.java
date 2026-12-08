// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.huangguo;

import android.content.Context;
import android.util.Log;
import com.hgtv.star.content.api.CatalogRequest;
import com.hgtv.star.content.api.CatalogTabDescriptor;
import com.hgtv.star.content.api.CatalogTabProvider;
import com.hgtv.star.content.api.ContentException;
import com.hgtv.star.content.api.ContentProvider;
import com.hgtv.star.content.api.DetailRequest;
import com.hgtv.star.content.api.FilterProvider;
import com.hgtv.star.content.api.FilterRow;
import com.hgtv.star.content.api.HomeFeed;
import com.hgtv.star.content.api.HomeRequest;
import com.hgtv.star.content.api.ImageDecryptProvider;
import com.hgtv.star.content.api.MediaCard;
import com.hgtv.star.content.api.MediaDetail;
import com.hgtv.star.content.api.MediaPage;
import com.hgtv.star.content.api.PlaybackProvider;
import com.hgtv.star.content.api.PlaybackRequest;
import com.hgtv.star.content.api.PlaybackSource;
import com.hgtv.star.content.api.PlatformDescriptor;
import com.hgtv.star.content.api.ProviderContext;
import com.hgtv.star.content.api.RankDescriptor;
import com.hgtv.star.content.api.RankProvider;
import com.hgtv.star.content.api.RankRequest;
import com.hgtv.star.content.api.RecommendEvent;
import com.hgtv.star.content.api.RecommendProvider;
import com.hgtv.star.content.api.RecommendRequest;
import com.hgtv.star.content.api.RecommendTabDescriptor;
import com.hgtv.star.content.api.RelatedProvider;
import com.hgtv.star.content.api.SearchHint;
import com.hgtv.star.content.api.SearchProvider;
import com.hgtv.star.content.api.SearchRequest;
import com.hgtv.star.content.api.SuggestProvider;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * huangguo 官方源内容插件（只走官方源，无 HPP 桥）。
 *
 * 直接对接 huangguo 官网 dx150-edge-v1 加密通道：
 * ECDH P-256 → HKDF-SHA256 → AES-256-GCM。线路从地址发布页 publish.js 解析，
 * 当前线路不可用时自动轮换固定线路。
 */
public final class HuangguoProvider implements ContentProvider, CatalogTabProvider, SearchProvider, SuggestProvider,
        FilterProvider, RelatedProvider, PlaybackProvider, RecommendProvider, RankProvider, ImageDecryptProvider {
    private static final String TAG = "HuangguoProvider";
    static final String TOPIC_RANK_PREFIX = "topic:";
    private static final long TOPICS_TTL_MS = 10L * 60L * 1000L;
    private static final byte[] IMAGE_KEY = "f5d965df75336270".getBytes(StandardCharsets.UTF_8);
    private static final byte[] IMAGE_IV = "97b60394abc2fbe1".getBytes(StandardCharsets.UTF_8);
    private static final List<RankDescriptor> DEFAULT_TOPIC_RANKS = Collections.unmodifiableList(Arrays.asList(
            new RankDescriptor(TOPIC_RANK_PREFIX + "huangguoduanjuyuanchuang", "原创爆款", "原创爆款", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "hot-aiduanju", "精品高分", "精品高分", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "luanlun-aiduanju", "家庭伦理", "家庭伦理", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "paranormal-aiduanju", "灵异诡事", "灵异诡事", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "xiaoyuan-qingcun", "校园青春", "校园青春", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "aimori-chongsheng", "末世重生", "末世重生", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "baihe-nvtong", "百合女同", "百合女同", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "xiangcun-aichengren", "田园乡村", "田园乡村", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "gufen-wuxiachuanyue", "古风穿越", "古风穿越", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "xianxia-qihuanyaoxiai", "仙侠奇幻", "仙侠奇幻", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "tiancai-nantong", "天菜男同", "天菜男同", "topic"),
            new RankDescriptor(TOPIC_RANK_PREFIX + "oumei-duanju", "欧美精选", "欧美精选", "topic")
    ));

    private final ProviderContext context;
    private final Object apiLock = new Object();
    private volatile HgApiRuntime api;
    private final HgApiModels models = new HgApiModels();
    private volatile boolean cdnResolved = false;
    private volatile List<RankDescriptor> cachedTopicRanks = DEFAULT_TOPIC_RANKS;
    private volatile long topicsFetchedAtMs = 0L;
    private final AtomicBoolean topicsRefreshing = new AtomicBoolean(false);

    HuangguoProvider(ProviderContext context) {
        this.context = context;
    }

    @Override public PlatformDescriptor descriptor() {
        return HuangguoPlatform.DESCRIPTOR;
    }

    // ===== 官方源运行时 =====

    private HgApiRuntime api() throws ContentException {
        HgApiRuntime current = api;
        if (current != null) return current;
        synchronized (apiLock) {
            if (api == null) api = new HgApiRuntime();
            return api;
        }
    }

    private JSONObject apiCall(String method, String path, JSONObject body) throws Exception {
        return api().call(method, path, body);
    }

    private void resolveCdn() {
        if (cdnResolved) return;
        try {
            JSONObject config = apiCall("GET", "/api/site/config", null);
            JSONObject data = config.optJSONObject("data");
            JSONObject webp = data == null ? null : data.optJSONObject("webp");
            String base = webp == null ? "" : webp.optString("base", "").trim();
            if (base.isEmpty() && data != null) {
                base = data.optString("cdn_host", "").trim();
            }
            if (!base.isEmpty()) {
                models.setCdnBase(base);
                cdnResolved = true;
            }
        } catch (Exception error) {
            Log.w(TAG, "resolveCdn failed", error);
        }
    }

    private static int parseCursor(String cursor, int fallback) {
        if (cursor == null || cursor.trim().isEmpty()) return fallback;
        try { return Math.max(1, Integer.parseInt(cursor.trim())); }
        catch (NumberFormatException error) { return fallback; }
    }

    private static String encode(String value) {
        try {
            return java.net.URLEncoder.encode(value, "UTF-8");
        } catch (Exception error) {
            return value == null ? "" : value.replace(" ", "%20");
        }
    }

    // ===== ContentProvider =====

    @Override public HomeFeed home(HomeRequest request) throws ContentException {
        try {
            resolveCdn();
            JSONObject response = apiCall("GET", "/api/home", null);
            List<com.hgtv.star.content.api.HomeSection> sections = models.sections(response);
            return sections.isEmpty() ? HomeFeed.empty() : new HomeFeed(sections);
        } catch (Exception error) {
            Log.w(TAG, "home failed", error);
            throw ContentException.wrap(error);
        }
    }

    @Override public List<CatalogTabDescriptor> catalogTabs() {
        return Arrays.asList(
                new CatalogTabDescriptor("all", "全部", "", "全部剧集"),
                new CatalogTabDescriptor("ai-duanju", "AI短剧", "ai-duanju", "AI短剧"),
                new CatalogTabDescriptor("ai-manju", "AI漫剧", "ai-manju", "AI漫剧"),
                new CatalogTabDescriptor("original", "黄果原创", "original", "黄果原创")
        );
    }

    @Override public MediaPage catalog(CatalogRequest request) throws ContentException {
        try {
            resolveCdn();
            String path = catalogPath(request);
            return models.page(apiCall("GET", path, null));
        } catch (Exception error) {
            Log.w(TAG, "catalog failed", error);
            throw ContentException.wrap(error);
        }
    }

    static String catalogPath(CatalogRequest request) {
        int page = Math.max(1, request.getPage());
        int size = Math.max(1, request.getPageSize());
        String sort = trimOrEmpty(request.getFilters().get("sort"));
        String category = trimOrEmpty(request.getCatalogId());
        if (category.isEmpty() || "all".equals(category)) {
            category = trimOrEmpty(request.getFilters().get("categoryId"));
        }
        if ("original".equals(category)) {
            String path = "/api/videos?page=" + page + "&size=" + size + "&is_original=1";
            if (!sort.isEmpty() && !"all".equals(sort)) {
                path += "&sort=" + encode(sort);
            }
            return path;
        }
        if (!category.isEmpty() && !"all".equals(category)) {
            String path = "/api/videos/category/" + encode(category) + "?page=" + page + "&size=" + size;
            if (!sort.isEmpty() && !"all".equals(sort)) {
                path += "&sort=" + encode(sort);
            }
            return path;
        }
        if (!sort.isEmpty() && !"all".equals(sort)) {
            return "/api/videos/sort/" + encode(sort) + "?page=" + page + "&size=" + size;
        }
        return "/api/videos?page=" + page + "&size=" + size;
    }

    private static String trimOrEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    @Override public MediaDetail detail(DetailRequest request) throws ContentException {
        try {
            resolveCdn();
            MediaDetail detail = models.detail(apiCall("GET", "/api/videos/" + encode(request.getMediaId()), null));
            if (detail == null) throw ContentException.of(ContentException.NOT_FOUND, "内容不存在");
            return detail;
        } catch (ContentException error) {
            throw error;
        } catch (Exception error) {
            Log.w(TAG, "detail failed", error);
            throw ContentException.wrap(error);
        }
    }

    @Override public MediaPage search(SearchRequest request) throws ContentException {
        try {
            resolveCdn();
            int page = Math.max(1, request.getPage());
            int size = Math.max(1, request.getPageSize());
            return models.page(apiCall("GET", "/api/search?q=" + encode(request.getKeyword())
                    + "&page=" + page + "&size=" + size, null));
        } catch (Exception error) {
            Log.w(TAG, "search failed", error);
            throw ContentException.wrap(error);
        }
    }

    @Override public List<SearchHint> suggest(String keyword, int count) throws ContentException {
        try {
            JSONObject response = apiCall("GET", "/api/search/suggest?q=" + encode(keyword), null);
            JSONObject data = HgApiModels.unwrap(response);
            if (data == null) return Collections.emptyList();
            JSONArray rows = data.optJSONArray("items");
            if (rows == null) rows = data.optJSONArray("suggests");
            if (rows == null) rows = data.optJSONArray("values");
            if (rows == null) return Collections.emptyList();
            List<SearchHint> result = new ArrayList<>();
            for (int index = 0; index < rows.length() && result.size() < count; index++) {
                String text = rows.opt(index) instanceof JSONObject
                        ? rows.optJSONObject(index).optString("name", "").trim()
                        : rows.optString(index, "").trim();
                if (!text.isEmpty()) result.add(new SearchHint(text, null, "keyword"));
            }
            return result;
        } catch (Exception error) {
            Log.w(TAG, "suggest failed", error);
            throw ContentException.wrap(error);
        }
    }

    @Override public List<String> hotSearches(int limit) throws ContentException {
        try {
            int target = Math.max(10, limit);
            int queryLimit = Math.max(20, target);
            JSONObject tagsResponse = null;
            Exception tagsError = null;
            try {
                tagsResponse = apiCall("GET", "/api/search/tags/hot?limit=" + queryLimit, null);
            } catch (Exception error) {
                tagsError = error;
            }
            List<String> merged = mergeHotTerms(target, tagsResponse);
            if (merged.size() >= target) return merged;
            JSONObject hotResponse = null;
            try {
                hotResponse = apiCall("GET", "/api/search/hot?limit=" + queryLimit, null);
            } catch (Exception error) {
                if (merged.isEmpty() && tagsError != null) throw tagsError;
                if (merged.isEmpty()) throw error;
            }
            return mergeHotTerms(target, tagsResponse, hotResponse);
        } catch (Exception error) {
            Log.w(TAG, "hotSearches failed", error);
            throw ContentException.wrap(error);
        }
    }

    static List<String> mergeHotTerms(int limit, JSONObject... responses) {
        if (limit <= 0 || responses == null) return Collections.emptyList();
        Set<String> unique = new LinkedHashSet<>();
        for (JSONObject response : responses) {
            if (response == null) continue;
            for (String term : parseHotTerms(response, limit)) {
                unique.add(term);
                if (unique.size() >= limit) break;
            }
            if (unique.size() >= limit) break;
        }
        return new ArrayList<>(unique);
    }

    static List<String> parseHotTerms(JSONObject response, int limit) {
        JSONObject data = HgApiModels.unwrap(response);
        if (data == null || limit <= 0) return Collections.emptyList();
        JSONArray rows = data.optJSONArray("items");
        if (rows == null) rows = data.optJSONArray("tags");
        if (rows == null) rows = data.optJSONArray("keywords");
        if (rows == null) return Collections.emptyList();
        Set<String> unique = new LinkedHashSet<>();
        for (int index = 0; index < rows.length() && unique.size() < limit; index++) {
            Object raw = rows.opt(index);
            String text = "";
            if (raw instanceof JSONObject) {
                JSONObject row = (JSONObject) raw;
                text = firstNonBlank(
                        row.optString("name", ""),
                        row.optString("word", ""),
                        row.optString("keyword", ""),
                        row.optString("tag", ""),
                        row.optString("title", "")
                );
            } else if (raw != null) {
                text = String.valueOf(raw).trim();
            }
            if (!text.isEmpty()) unique.add(text);
        }
        return new ArrayList<>(unique);
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null) {
                String trimmed = candidate.trim();
                if (!trimmed.isEmpty()) return trimmed;
            }
        }
        return "";
    }

    @Override public List<FilterRow> filters(String catalogId) throws ContentException {
        boolean includeCategories = catalogId == null || catalogId.trim().isEmpty() || "all".equals(catalogId.trim());
        try {
            JSONObject categories = includeCategories ? apiCall("GET", "/api/site/categories/video", null) : null;
            JSONObject sorts = apiCall("GET", "/api/site/sorts/video", null);
            List<FilterRow> rows = models.filters(categories, sorts);
            if (!rows.isEmpty()) return rows;
            return builtInFilters(includeCategories);
        } catch (Exception error) {
            Log.w(TAG, "filters failed", error);
            return builtInFilters(includeCategories);
        }
    }

    private static List<FilterRow> builtInFilters(boolean includeCategories) {
        List<FilterRow> rows = new ArrayList<>();
        if (includeCategories) {
            rows.add(new FilterRow("categoryId", "分类", Arrays.asList(
                    new com.hgtv.star.content.api.FilterOption("ai-duanju", "短剧"),
                    new com.hgtv.star.content.api.FilterOption("ai-manju", "漫剧"),
                    new com.hgtv.star.content.api.FilterOption("original", "黄果原创")
            )));
        }
        rows.add(new FilterRow("sort", "排序", Arrays.asList(
                new com.hgtv.star.content.api.FilterOption("new", "最近更新"),
                new com.hgtv.star.content.api.FilterOption("popular", "当前最热"),
                new com.hgtv.star.content.api.FilterOption("watchings", "正在播放"),
                new com.hgtv.star.content.api.FilterOption("xiaolan", "小蓝原创")
        )));
        return rows;
    }

    // ===== ImageDecryptProvider =====

    @Override public byte[] decryptImage(String url, byte[] data) {
        if (data == null || data.length < 16 || isPlainImage(data)) return data;
        try {
            byte[] input = (data.length & 15) == 0 ? data : Arrays.copyOf(data, (data.length + 15) & ~15);
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(IMAGE_KEY, "AES"), new IvParameterSpec(IMAGE_IV));
            byte[] plain = cipher.doFinal(input);
            byte[] trimmed = plain.length == data.length ? plain : Arrays.copyOf(plain, data.length);
            return isPlainImage(trimmed) ? trimmed : data;
        } catch (Exception ignored) {
            return data;
        }
    }

    private static boolean isPlainImage(byte[] bytes) {
        if (bytes.length < 12) return false;
        int b0 = bytes[0] & 0xFF;
        int b1 = bytes[1] & 0xFF;
        int b2 = bytes[2] & 0xFF;
        int b3 = bytes[3] & 0xFF;
        // JPEG
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return true;
        // PNG
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return true;
        // GIF8
        if (b0 == 'G' && b1 == 'I' && b2 == 'F' && b3 == '8') return true;
        // RIFF....WEBP
        return b0 == 'R' && b1 == 'I' && b2 == 'F' && b3 == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
    }

    @Override public List<MediaCard> related(String mediaId) throws ContentException {
        try {
            resolveCdn();
            List<MediaCard> direct = models.related(apiCall("GET", "/api/videos/" + encode(mediaId) + "/related", null));
            if (!direct.isEmpty()) return direct;
            // 个别剧集相关列表为空时，用推荐流兜底（剔除当前剧），保证详情页都有猜你喜欢。
            MediaPage fallback = models.page(apiCall("GET", "/api/feed/recommend?page=1&size=12", null));
            List<MediaCard> result = new ArrayList<>();
            for (MediaCard card : fallback.getItems()) {
                if (card != null && !card.getId().equals(mediaId)) {
                    result.add(card);
                    if (result.size() >= 10) break;
                }
            }
            return result;
        } catch (Exception error) {
            Log.w(TAG, "related failed", error);
            throw ContentException.wrap(error);
        }
    }

    @Override public PlaybackSource resolve(PlaybackRequest request) throws ContentException {
        String episodeId = request.getEpisodeId();
        if (episodeId == null || episodeId.trim().isEmpty()) {
            MediaDetail detail = detail(new DetailRequest(request.getPlatformId(), request.getMediaId(), false));
            if (detail.getEpisodes().isEmpty()) throw ContentException.of(ContentException.NOT_FOUND, "没有可播放分集");
            episodeId = detail.getEpisodes().get(0).getId();
        }
        try {
            JSONObject response = apiCall("POST",
                    "/api/videos/" + encode(request.getMediaId())
                            + "/episodes/" + encode(episodeId) + "/playback",
                    new JSONObject());
            return models.playback(response, request.getMediaId(), episodeId, request.getMaxQuality());
        } catch (ContentException error) {
            throw error;
        } catch (Exception error) {
            Log.w(TAG, "playback failed", error);
            throw ContentException.wrap(error);
        }
    }

    // ===== RecommendProvider =====

    @Override public List<RecommendTabDescriptor> recommendTabs() {
        List<RecommendTabDescriptor> tabs = new ArrayList<>();
        tabs.add(new RecommendTabDescriptor("recommend", "推荐", "", "feed", "推荐流"));
        tabs.add(new RecommendTabDescriptor("ai-duanju", "短剧", "ai-duanju", "feed", ""));
        tabs.add(new RecommendTabDescriptor("ai-manju", "漫剧", "ai-manju", "feed", "AI漫剧"));
        return tabs;
    }

    @Override public MediaPage recommend(RecommendRequest request) throws ContentException {
        try {
            resolveCdn();
            int page = request.getOffset() / Math.max(1, request.getLimit()) + 1;
            int size = Math.max(1, request.getLimit());
            String tab = request.getTab();
            String genre = request.getGenres().isEmpty() ? "" : request.getGenres().get(0);
            String path;
            if ("ai-duanju".equals(tab) || "ai-duanju".equals(genre)) {
                path = "/api/videos/category/ai-duanju?page=" + page + "&size=" + size;
            } else if ("ai-manju".equals(tab) || "ai-manju".equals(genre)) {
                path = "/api/videos/category/ai-manju?page=" + page + "&size=" + size;
            } else {
                path = "/api/feed/recommend?page=" + page + "&size=" + size;
            }
            return models.page(apiCall("GET", path, null));
        } catch (Exception error) {
            Log.w(TAG, "recommend failed", error);
            throw ContentException.wrap(error);
        }
    }

    @Override public void report(RecommendEvent event) {
        // 官方源推荐流不接收曝光上报；静默丢弃。
    }

    // ===== RankProvider =====

    @Override public List<RankDescriptor> ranks() {
        maybeRefreshTopicsAsync();
        List<RankDescriptor> rows = new ArrayList<>();
        rows.add(new RankDescriptor("hot", "热播榜", "热力指数", "rank"));
        rows.add(new RankDescriptor("recommend", "推荐榜", "平台推荐", "rank"));
        rows.add(new RankDescriptor("potential", "飙升榜", "上升最快", "rank"));
        rows.addAll(cachedTopicRanks);
        return rows;
    }

    private void maybeRefreshTopicsAsync() {
        long now = System.currentTimeMillis();
        if (topicsFetchedAtMs > 0L && now - topicsFetchedAtMs < TOPICS_TTL_MS) return;
        if (!topicsRefreshing.compareAndSet(false, true)) return;
        Thread worker = new Thread(() -> {
            try {
                resolveCdn();
                List<RankDescriptor> loaded = new ArrayList<>();
                Set<String> seen = new LinkedHashSet<>();
                int page = 1;
                int pages = 1;
                while (page <= pages && page <= 5) {
                    JSONObject response = apiCall("GET", "/api/topics?page=" + page + "&size=50", null);
                    for (RankDescriptor topic : parseTopics(response)) {
                        if (seen.add(topic.getId())) loaded.add(topic);
                    }
                    JSONObject data = HgApiModels.unwrap(response);
                    JSONObject pagination = data == null ? null : data.optJSONObject("pagination");
                    pages = pagination != null ? Math.max(1, pagination.optInt("pages", 1))
                            : (data == null ? 1 : Math.max(1, data.optInt("pages", 1)));
                    page++;
                }
                if (!loaded.isEmpty()) {
                    cachedTopicRanks = Collections.unmodifiableList(loaded);
                }
                topicsFetchedAtMs = System.currentTimeMillis();
            } catch (Exception error) {
                Log.w(TAG, "refreshTopicsAsync failed", error);
            } finally {
                topicsRefreshing.set(false);
            }
        }, "hg-topics-refresh");
        worker.setDaemon(true);
        worker.start();
    }

    static List<RankDescriptor> parseTopics(JSONObject response) {
        JSONObject data = HgApiModels.unwrap(response);
        if (data == null) return Collections.emptyList();
        JSONArray items = data.optJSONArray("items");
        if (items == null) return Collections.emptyList();
        List<RankDescriptor> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (int index = 0; index < items.length(); index++) {
            JSONObject row = items.optJSONObject(index);
            if (row == null) continue;
            String slug = row.optString("slug", "").trim();
            String title = row.optString("title", row.optString("name", "")).trim();
            if (slug.isEmpty()) slug = String.valueOf(row.optLong("id", 0L)).trim();
            if (slug.isEmpty() || "0".equals(slug) || title.isEmpty()) continue;
            String id = TOPIC_RANK_PREFIX + slug;
            if (!seen.add(id)) continue;
            // 已内置短标题的专题保留定制简称，防止后台刷新被服务端长标题覆盖。
            String label = preferredTopicTitle(id, title);
            result.add(new RankDescriptor(id, label, label, "topic"));
        }
        return result;
    }

    private static String preferredTopicTitle(String id, String fallback) {
        for (RankDescriptor item : DEFAULT_TOPIC_RANKS) {
            if (item.getId().equals(id)) return item.getTitle();
        }
        return fallback;
    }

    static String topicPath(RankRequest request) {
        String rawId = request.getRankId() == null ? "" : request.getRankId().trim();
        String slug = rawId.startsWith(TOPIC_RANK_PREFIX)
                ? rawId.substring(TOPIC_RANK_PREFIX.length()).trim()
                : rawId;
        int page = Math.max(1, request.getPage());
        String cursor = request.getCursor() == null ? "" : request.getCursor().trim();
        if (!cursor.isEmpty()) {
            try {
                page = Math.max(1, Integer.parseInt(cursor));
            } catch (NumberFormatException ignored) {
            }
        }
        int size = request.getPageSize() > 0 ? request.getPageSize() : 20;
        return "/api/topics/" + encode(slug) + "?page=" + page + "&size=" + size;
    }

    @Override public MediaPage rank(RankRequest request) throws ContentException {
        try {
            resolveCdn();
            String rankId = request.getRankId() == null ? "" : request.getRankId().trim();
            if (rankId.startsWith(TOPIC_RANK_PREFIX)) {
                JSONObject response = apiCall("GET", topicPath(request), null);
                JSONObject data = HgApiModels.unwrap(response);
                if (data == null) return MediaPage.empty();
                JSONObject videos = data.optJSONObject("videos");
                return models.pageFromData(videos != null ? videos : data);
            }
            JSONObject response = apiCall("GET", "/api/ranks/" + encode(rankId), null);
            JSONObject data = HgApiModels.unwrap(response);
            if (data == null) return MediaPage.empty();
            JSONArray items = data.optJSONArray("items");
            List<MediaCard> cards = new ArrayList<>();
            if (items != null) {
                for (int index = 0; index < items.length(); index++) {
                    JSONObject row = items.optJSONObject(index);
                    if (row == null) continue;
                    long videoId = row.optLong("video_id", row.optLong("id", 0L));
                    String title = row.optString("title", "").trim();
                    if (videoId <= 0 || title.isEmpty()) continue;
                    MediaCard.Builder builder = MediaCard.builder()
                            .id(String.valueOf(videoId))
                            .title(title)
                            .cover(coverUrl(row.opt("cover")))
                            .episodeCount(row.optInt("episode_count", 0))
                            .vertical(true)
                            .platformId(HuangguoPlatform.ID);
                    int rank = row.optInt("rank", 0);
                    if (rank > 0) builder.ranking(String.valueOf(rank));
                    double score = row.optDouble("score", 0.0D);
                    if (score > 0) builder.label("评分 " + (score == Math.floor(score) ? String.valueOf((int) score) : String.valueOf(score)));
                    List<String> tags = models.strings(row.optJSONArray("tags"));
                    if (!tags.isEmpty()) builder.tags(tags);
                    MediaCard card = builder.build();
                    if (card != null) cards.add(card);
                }
            }
            return new MediaPage(cards, false, "", null);
        } catch (Exception error) {
            Log.w(TAG, "rank failed", error);
            throw ContentException.wrap(error);
        }
    }

    /** rank 接口返回的 cover 是完整 URL，但仍走 coverUrl 兼容相对路径。 */
    private String coverUrl(Object value) {
        if (value == null) return "";
        String url = value instanceof String ? ((String) value).trim()
                : value instanceof JSONObject ? ((JSONObject) value).optString("url", "").trim() : "";
        if (url.isEmpty()) return "";
        if (url.startsWith("https://") || url.startsWith("http://")) return url;
        if (url.startsWith("/") && !models.cdnBase().isEmpty()) return models.cdnBase() + url;
        return url;
    }
}
