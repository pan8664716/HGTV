// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.huangguo;

import com.hgtv.star.content.api.Episode;
import com.hgtv.star.content.api.FilterOption;
import com.hgtv.star.content.api.FilterRow;
import com.hgtv.star.content.api.HomeSection;
import com.hgtv.star.content.api.MediaCard;
import com.hgtv.star.content.api.MediaDetail;
import com.hgtv.star.content.api.MediaPage;
import com.hgtv.star.content.api.PlaybackSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * huangguo 官方源 JSON → content-api DTO 映射。
 *
 * 官方源 cover 常返回相对路径（/upload_01/...），站点 config 里有 CDN base
 * （webp.base）；映射时统一转成完整 URL。播放接口返回 streams.main/hevc/preview。
 */
final class HgApiModels {
    private String cdnBase = "";

    void setCdnBase(String value) { this.cdnBase = value == null ? "" : value.trim(); }

    String cdnBase() { return cdnBase; }

    MediaCard card(JSONObject item) {
        if (item == null) return null;
        long id = item.optLong("id", 0L);
        String title = item.optString("title", "").trim();
        if (id <= 0 || title.isEmpty()) return null;
        String description = item.optString("description", "").trim();
        if (description.isEmpty()) description = item.optString("desc", "").trim();
        MediaCard.Builder builder = MediaCard.builder()
                .id(String.valueOf(id))
                .title(title)
                .cover(coverUrl(item.opt("cover")))
                .description(description)
                .episodeCount(item.optInt("episode_count", item.optInt("total_episodes", 0)))
                .heat(item.optLong("hot", 0L))
                .vertical(true)
                .platformId(HuangguoPlatform.ID);
        JSONObject author = item.optJSONObject("author");
        if (author != null) {
            String name = author.optString("name", "").trim();
            if (!name.isEmpty()) builder.author(name);
        }
        if (item.optBoolean("is_finished", false)) builder.badge("已完结");
        if (item.optInt("is_original", 0) == 1) builder.extra("hg.original", "1");
        double score = item.optDouble("score", 0.0D);
        if (score > 0) builder.label("评分 " + (score == Math.floor(score) ? String.valueOf((int) score) : String.valueOf(score)));
        List<String> tags = strings(item.optJSONArray("tags"));
        if (!tags.isEmpty()) builder.tags(tags);
        return builder.build();
    }

    List<MediaCard> cards(JSONArray items) {
        List<MediaCard> result = new ArrayList<>();
        if (items != null) {
            for (int index = 0; index < items.length(); index++) {
                MediaCard card = card(items.optJSONObject(index));
                if (card != null) result.add(card);
            }
        }
        return result;
    }

    private List<MediaCard> bannerCards(JSONArray items) {
        List<MediaCard> result = new ArrayList<>();
        if (items == null) return result;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            if (item == null) continue;
            long videoId = item.optLong("video_id", item.optLong("id", 0L));
            String desc = item.optString("desc", item.optString("description", "")).trim();
            String title = item.optString("title", "").trim();
            if (title.isEmpty() && !desc.isEmpty()) {
                int nl = desc.indexOf('\n');
                String line = (nl > 0 ? desc.substring(0, nl) : desc).trim();
                title = line.length() > 18 ? line.substring(0, 18) + "…" : line;
            }
            Object coverRaw = item.opt("image");
            if (coverRaw == null) coverRaw = item.opt("cover");
            String cover = coverUrl(coverRaw);
            if (videoId <= 0 || title.isEmpty()) continue;
            MediaCard.Builder builder = MediaCard.builder()
                    .id(String.valueOf(videoId))
                    .title(title)
                    .cover(cover)
                    .description(desc)
                    .vertical(true)
                    .platformId(HuangguoPlatform.ID);
            double score = item.optDouble("score", 0.0D);
            if (score > 0) builder.label("评分 " + (score == Math.floor(score) ? String.valueOf((int) score) : String.valueOf(score)));
            result.add(builder.build());
        }
        return result;
    }

    MediaPage page(JSONObject response) {
        return pageFromData(unwrap(response));
    }

    MediaPage pageFromData(JSONObject data) {
        if (data == null) return MediaPage.empty();
        List<MediaCard> rows = cards(data.optJSONArray("items"));
        // 官方源两种分页形态：扁平 {page,size,total,pages} 和嵌套 {pagination:{page,pages,size,total}}。
        JSONObject pagination = data.optJSONObject("pagination");
        long page = pagination != null ? pagination.optLong("page", data.optLong("page", 1L))
                : data.optLong("page", 1L);
        long size = pagination != null ? pagination.optLong("size", data.optLong("size", rows.size()))
                : data.optLong("size", rows.size());
        long total = pagination != null ? pagination.optLong("total", data.optLong("total", rows.size()))
                : data.optLong("total", rows.size());
        long pages = pagination != null ? pagination.optLong("pages", data.optLong("pages", 0L))
                : data.optLong("pages", 0L);
        if (pages == 0 && size > 0) pages = (total + size - 1) / size;
        boolean hasMore = page < pages;
        return new MediaPage(rows, hasMore, hasMore ? String.valueOf(page + 1) : "", null);
    }

    List<HomeSection> sections(JSONObject response) {
        List<HomeSection> result = new ArrayList<>();
        JSONObject data = unwrap(response);
        if (data == null) return result;
        List<MediaCard> banners = bannerCards(arrayOf(data, "banners"));
        if (!banners.isEmpty()) result.add(new HomeSection("hg-banner", "推荐", HomeSection.STYLE_BANNER, banners, false, "", null));
        List<MediaCard> featured = cards(arrayOf(data, "featured"));
        if (!featured.isEmpty()) result.add(new HomeSection("hg-featured", "精选", HomeSection.STYLE_RAIL, featured, false, "", null));
        List<MediaCard> latest = cards(arrayOf(data, "latest"));
        if (!latest.isEmpty()) result.add(new HomeSection("hg-latest", "最近更新", HomeSection.STYLE_RAIL, latest, false, "", null));
        JSONArray cateRec = data.optJSONArray("cate_rec");
        if (cateRec != null) {
            for (int index = 0; index < cateRec.length(); index++) {
                JSONObject group = cateRec.optJSONObject(index);
                if (group == null) continue;
                String cateName = group.optString("cate_name", "").trim();
                if (cateName.isEmpty()) continue;
                List<MediaCard> cards = cards(group.optJSONArray("videos"));
                if (cards.isEmpty()) continue;
                result.add(new HomeSection("hg-cate-" + group.optInt("cate_id", index), cateName, HomeSection.STYLE_RAIL, cards, false, "", null));
            }
        }
        return result;
    }

    MediaDetail detail(JSONObject response) {
        JSONObject data = unwrap(response);
        if (data == null) return null;
        MediaCard card = card(data);
        if (card == null) return null;
        List<Episode> episodes = new ArrayList<>();
        JSONArray rows = data.optJSONArray("episodes");
        if (rows != null) {
            for (int index = 0; index < rows.length(); index++) {
                JSONObject row = rows.optJSONObject(index);
                if (row == null) continue;
                int epNum = row.optInt("ep_num", index + 1);
                if (epNum <= 0) epNum = index + 1;
                String title = row.optString("title", "").trim();
                if (title.isEmpty()) title = "第" + epNum + "集";
                boolean locked = row.optInt("status", 1) != 1;
                episodes.add(new Episode(
                        String.valueOf(epNum),
                        epNum,
                        title,
                        "",
                        Math.max(0L, row.optLong("duration", 0L) * 1000L),
                        locked,
                        null
                ));
            }
        }
        return new MediaDetail(card, episodes, episodes.isEmpty(), false, null, new LinkedHashMap<>());
    }

    List<MediaCard> related(JSONObject response) {
        JSONObject data = unwrap(response);
        if (data == null) return Collections.emptyList();
        JSONArray items = data.optJSONArray("items");
        if (items == null) items = data.optJSONArray("related");
        return cards(items);
    }

    PlaybackSource playback(JSONObject response, String mediaId, String episodeId, int requestedQuality)
            throws com.hgtv.star.content.api.ContentException {
        JSONObject data = unwrap(response);
        if (data == null) throw com.hgtv.star.content.api.ContentException.of(
                com.hgtv.star.content.api.ContentException.NOT_FOUND, "没有播放信息");
        JSONObject streams = data.optJSONObject("streams");
        if (streams == null) throw com.hgtv.star.content.api.ContentException.of(
                com.hgtv.star.content.api.ContentException.NOT_FOUND, "没有可播放流");
        String url = streams.optString("main", "").trim();
        if (url.isEmpty()) url = streams.optString("hevc", "").trim();
        if (url.isEmpty()) url = streams.optString("preview", "").trim();
        if (url.isEmpty()) throw com.hgtv.star.content.api.ContentException.of(
                com.hgtv.star.content.api.ContentException.NOT_FOUND, "第" + episodeId + "集暂无可用播放地址");
        Map<String, String> headers = new LinkedHashMap<>();
        JSONObject cdn = data.optJSONObject("cdn");
        if (cdn != null) {
            String authKey = cdn.optString("authKey", "").trim();
            String authValue = cdn.optString("authValue", "").trim();
            if (!authKey.isEmpty() && !authValue.isEmpty()) headers.put(authKey, authValue);
        }
        return PlaybackSource.builder()
                .url(url)
                .headers(headers)
                .qualityLabel("HLS")
                .requestedQuality(Math.max(0, requestedQuality))
                .hls(true)
                .plainText(true)
                .cacheKey("hg:" + mediaId + ":" + episodeId)
                .expiresAtMs(Math.max(0L, data.optLong("timestamp", 0L) * 1000L))
                .build();
    }

    /** 站点分类 + 排序 → 筛选行（剔除已下线分类，补齐可用原创筛选）。 */
    List<FilterRow> filters(JSONObject siteCategories, JSONObject siteSorts) {
        List<FilterRow> result = new ArrayList<>();
        List<FilterOption> categoryOptions = categoryOptions(siteCategories);
        if (!categoryOptions.isEmpty()) result.add(new FilterRow("categoryId", "分类", categoryOptions));
        List<FilterOption> sortOptions = routeOptions(siteSorts);
        if (!sortOptions.isEmpty()) result.add(new FilterRow("sort", "排序", sortOptions));
        return result;
    }

    private List<FilterOption> categoryOptions(JSONObject response) {
        if (response == null) return Collections.emptyList();
        List<FilterOption> parsed = routeOptions(response);
        List<FilterOption> filtered = new ArrayList<>();
        boolean hasOriginal = false;
        for (FilterOption option : parsed) {
            // 站点目录仍下发 ai-mogai / ai-huanlian，但后端均返回 HTTP 410 内容已下线。
            if ("ai-mogai".equals(option.getId()) || "ai-huanlian".equals(option.getId())) continue;
            if ("original".equals(option.getId())) hasOriginal = true;
            filtered.add(option);
        }
        if (!filtered.isEmpty() && !hasOriginal) {
            filtered.add(new FilterOption("original", "黄果原创"));
        }
        return filtered;
    }

    List<String> strings(JSONArray values) {
        List<String> result = new ArrayList<>();
        if (values != null) for (int index = 0; index < values.length(); index++) {
            String value = values.optString(index, "").trim();
            if (!value.isEmpty()) result.add(value);
        }
        return result;
    }

    private List<FilterOption> routeOptions(JSONObject response) {
        JSONObject data = unwrap(response);
        if (data == null) return Collections.emptyList();
        List<FilterOption> options = new ArrayList<>();
        JSONArray rows = data.optJSONArray("items");
        if (rows != null) {
            for (int index = 0; index < rows.length(); index++) {
                JSONObject row = rows.optJSONObject(index);
                if (row == null) continue;
                String route = row.optString("route", "").trim();
                String name = row.optString("name", "").trim();
                if (!route.isEmpty() && !name.isEmpty()) options.add(new FilterOption(route, name));
            }
        }
        return options;
    }

    /** data.optJSONArray(name)，字段为对象时取它的 items 数组。 */
    private static JSONArray arrayOf(JSONObject data, String name) {
        if (data == null) return null;
        JSONArray array = data.optJSONArray(name);
        if (array != null) return array;
        JSONObject object = data.optJSONObject(name);
        return object == null ? null : object.optJSONArray("items");
    }

    /** {status:1, data:{...}, msg:""} → data；status != 1 抛业务异常。 */
    static JSONObject unwrap(JSONObject response) {
        if (response == null) return null;
        if (response.optInt("status", -1) != 1) {
            String msg = response.optString("msg", "");
            throw new HgApiRuntime.HgApiException(response.optInt("status", 0), msg.isEmpty() ? "上游返回异常" : msg);
        }
        return response.optJSONObject("data");
    }

    /** cover：相对路径补 CDN base；完整 URL 原样返回。 */
    private String coverUrl(Object value) {
        if (value == null) return "";
        String url = value instanceof String ? ((String) value).trim()
                : value instanceof JSONObject ? ((JSONObject) value).optString("url", "").trim() : "";
        if (url.isEmpty()) return "";
        if (url.startsWith("https://") || url.startsWith("http://")) return url;
        if (url.startsWith("/") && !cdnBase.isEmpty()) return cdnBase + url;
        return url;
    }
}
