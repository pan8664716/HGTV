// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 应用级可调参数的唯一来源，供 core、shared、手机端和电视端共同引用。
 *
 * 使用约定：
 * - 需要调网络、启动、缓存、推荐、播放、弹幕或交互节奏时，优先只改本文件。
 * - 协议字段名、设备身份、状态机枚举、颜色 / 圆角 / 字体等设计令牌仍留在各自模块。
 * - 原文件里的公开常量继续作为兼容别名，但不要再在别名处写第二份数值。
 */
object AppConfig {
    /**
     * 网络请求、DNS、TNC 和会话保活参数。
     *
     * 除特别标注外，时间单位为毫秒；OkHttp 的 timeout 使用秒。
     */
    object Network {
        /** 业务请求共用的连接 / 读取 / 写入 / 整次调用超时，单位秒。 */
        const val REQUEST_TIMEOUT_SECONDS = 20L

        /** [REQUEST_TIMEOUT_SECONDS] 对应的毫秒值，供协程、预算和本地同步使用。 */
        const val REQUEST_TIMEOUT_MS = REQUEST_TIMEOUT_SECONDS * 1_000L

        /** HttpURLConnection 只接受 Int 毫秒，避免调用点各写一份 20_000。 */
        const val REQUEST_TIMEOUT_MS_INT = 20_000

        /** DNS 成功结果在内存中的有效期；短视频 CDN 在一次观看会话内通常不变。 */
        const val DNS_MEMORY_TTL_MS = 10L * 60L * 1_000L

        /** DNS 落盘结果直接视为有效的时长。 */
        const val DNS_DISK_TTL_MS = 30L * 60L * 1_000L

        /** 系统 DNS 失败时允许使用旧落盘 IP 的兜底窗口；视频 CDN 不走这条兜底。 */
        const val DNS_FALLBACK_TTL_MS = 30L * 60L * 1_000L

        /** DNS 内存表最多保存多少主机，超过后整体清空，避免冷启动优化无限增长。 */
        const val DNS_MAX_HOSTS = 32

        /** 启动时等待 DNS 磁盘缓存载入的上限，超过就直接走系统解析。 */
        const val DNS_DISK_READY_WAIT_MS = 300L

        /** 单个公共 DNS 服务器超时；UDP 失败后同一条查询还可能再走 TCP。 */
        const val PUBLIC_DNS_TIMEOUT_MS = 1_500

        /** TNC 服务端没有下发更新周期时使用的默认刷新间隔。 */
        const val TNC_DEFAULT_UPDATE_INTERVAL_MS = 60L * 60L * 1_000L

        /** 服务端下发过短刷新周期时的下限，避免频繁请求配置。 */
        const val TNC_MIN_UPDATE_INTERVAL_MS = 5L * 60L * 1_000L

        /** 服务端下发过长刷新周期时的上限，避免配置长期不更新。 */
        const val TNC_MAX_UPDATE_INTERVAL_MS = 24L * 60L * 60L * 1_000L

        /** TNC 刷新前等待本地快照读取完成的最长时间。 */
        const val TNC_LOAD_WAIT_MS = 300L

        /** TNC 连续失败后的最大退避时间。 */
        const val TNC_MAX_BACKOFF_MS = 30L * 60L * 1_000L

        /** 会话心跳循环间隔；对齐原版 10 分钟心跳。 */
        const val SESSION_HEARTBEAT_INTERVAL_MS = 600_000L

        /** 会话循环自检延迟，用于发现心跳线程没有正常启动的情况。 */
        const val SESSION_SELF_CHECK_DELAY_MS = 60_000L

        /** frontier 通道恢复后的短延迟，给会话状态一个稳定的切换窗口。 */
        const val SESSION_FRONTIER_RESUME_MS = 3_000L

        /** 回到前台时两次补心跳之间的最小间隔。 */
        const val SESSION_FOREGROUND_MIN_GAP_MS = 60_000L

        /** 距上次成功心跳超过这个时间，回前台时补一次 token 续期。 */
        const val SESSION_RENEW_INTERVAL_MS = 30L * 60_000L

        /** 会话剩余不足这个时间时才提前续期，避免正常状态下多发请求。 */
        const val SESSION_RENEW_BEFORE_MS = 3L * 24L * 60L * 60L * 1_000L

        /** 封面图片请求超时，单位秒。 */
        const val IMAGE_TIMEOUT_SECONDS = 20L

        /** 局域网同步 HTTP 请求超时。 */
        const val LAN_TIMEOUT_MS = REQUEST_TIMEOUT_MS

        /** 扫码登录轮询间隔；过短会增加平台压力，过长会让确认状态延迟。 */
        const val QR_POLL_MS = 1_100L

        /** 会话响应体只嗅探开头这么多字节，避免为识别失效标记缓存整份正文。 */
        const val SESSION_SNIFF_LIMIT_BYTES = 32L * 1024L

        /** 播放传输连接池最多保留多少条空闲连接。 */
        const val PLAYBACK_TRANSPORT_MAX_IDLE = 4
    }

    /**
     * 启动关键路径预算。
     *
     * 这些预算到点后会取消对应请求，避免注册、推荐、详情或播放准备无限卡在加载态。
     */
    object Startup {
        /** 设备注册阶段最多等待多久。 */
        const val REGISTER_MS = Network.REQUEST_TIMEOUT_MS

        /** 推荐首屏首次请求预算；快照补齐和后续翻页不使用这个预算。 */
        const val FEED_FIRST_MS = Network.REQUEST_TIMEOUT_MS

        /** 详情首屏请求预算。 */
        const val DETAIL_MS = Network.REQUEST_TIMEOUT_MS

        /** 取播放地址阶段预算。 */
        const val STREAM_MS = Network.REQUEST_TIMEOUT_MS

        /** 播放器准备阶段预算。 */
        const val PREPARE_MS = Network.REQUEST_TIMEOUT_MS

        /** 首帧后普通延迟任务的兜底执行时间。 */
        const val DEFERRED_TASK_TIMEOUT_MS = 20_000L

        /** 首帧后 latest 任务的兜底执行时间；通常用于弹幕这类可覆盖任务。 */
        const val DEFERRED_LATEST_TIMEOUT_MS = 30_000L
    }

    /**
     * 目录、搜索、分页与目录缓存参数。
     */
    object Catalog {
        /** 逻辑页大小；榜单、分类和搜索都按这个条数归一。 */
        const val PAGE_SIZE = 100

        /** 首屏逻辑页大小；保留独立名称，便于以后单独调整首屏。 */
        const val FIRST_PAGE_SIZE = PAGE_SIZE

        /** 已加载内容只剩这么多条时提前取下一页。 */
        const val PREFETCH_REMAINING = 50

        /** 服务端允许的最大目录页码，防止异常游标无限翻页。 */
        const val MAX_PAGE = 100

        /** 一次追加失败后最多连续补取几页。 */
        const val PREFETCH_PAGES = 2

        /** 自动续页失败后的重试冷却时间。 */
        const val RETRY_COOLDOWN_MS = 3_000L

        /** 分类首屏请求条数。 */
        const val CATEGORY_FIRST_LIMIT = 20

        /** 分类后续页请求条数。 */
        const val CATEGORY_PAGE_LIMIT = 60

        /** 榜单接口单页返回条数；HAR 的 `cell/change` 固定每页 10 条。 */
        const val RANK_API_LIMIT = 10

        /** 推荐接口单页请求条数。 */
        const val RECOMMEND_PAGE_LIMIT = 20

        /** 官网搜索每页固定条数。 */
        const val WEB_SEARCH_PAGE_SIZE = 10

        /** 官网搜索单次批量拼接页数。 */
        const val WEB_SEARCH_BATCH = 10

        /** 官网搜索并发请求上限，过高会放大弱网下的超时概率。 */
        const val WEB_SEARCH_CONCURRENCY = 3

        /** 官网搜索失败后的重试次数。 */
        const val WEB_SEARCH_RETRY = 2

        /** 官网搜索重试间隔。 */
        const val WEB_SEARCH_RETRY_DELAY_MS = 200L

        /** 搜索关键词最大长度，手机和电视共用。 */
        const val WEB_SEARCH_QUERY_MAX = 30

        /** 首页 / 分类快照的最长使用时间。 */
        const val SNAPSHOT_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1_000L

        /** 快照编码默认保留的卡片数。 */
        const val SNAPSHOT_DEFAULT_ITEMS = 30

        /** 解码快照时允许的最大卡片数，防止坏文件撑爆内存。 */
        const val SNAPSHOT_MAX_DECODE_ITEMS = 100

        /** 单份快照 JSON 最大字符数。 */
        const val SNAPSHOT_MAX_VALUE_CHARS = 200_000

        /** 分类 / 榜单首屏缓存最多保留多少个筛选组合。 */
        const val PAGE_CACHE_MAX_ENTRIES = 24

        /** 每个缓存条目最多保存多少张卡片。 */
        const val PAGE_CACHE_MAX_ITEMS = 100

        /** 分类筛选面板缓存有效期；筛选项变化很慢，可以比内容缓存更长。 */
        const val PANEL_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1_000L
    }

    /**
     * 内容仓库的请求重试、缓存容量和子域上限。
     */
    object Content {
        /**
         * 动态内容平台目录地址。
         *
         * 与播放内核一样指向独立仓库的最新 Release 资产；应用只读
         * `releases/latest/download/content-plugins.json`，不读 main 分支。
         * 为空时设置页只显示随包内置的红果插件。
         */
        const val CONTENT_PLUGIN_CATALOG_URL =
            "https://gh-proxy.org/https://github.com/pan8664716/HGTV-content-plugins/releases/latest/download/content-plugins.json"

        /** 账号仓库预热后延迟多久开始账号请求，避免和首屏内容抢带宽。 */
        const val ACCOUNT_PRECONNECT_DELAY_MS = 2_000L

        /** 账号读请求失败后的重试次数。 */
        /** 账号写请求失败后的重试次数。 */
        const val ACCOUNT_WRITE_ATTEMPTS = 4

        /** 账号写请求第一次退避时间。 */
        const val ACCOUNT_WRITE_BACKOFF_1_MS = 1_200L

        /** 账号写请求第二次退避时间。 */
        const val ACCOUNT_WRITE_BACKOFF_2_MS = 4_000L

        /** 账号写请求第三次退避时间。 */
        const val ACCOUNT_WRITE_BACKOFF_3_MS = 12_000L

        /** 一次批量详情请求最多带多少集。 */
        const val MULTI_DETAIL_LIMIT = 50

        /** 历史记录删除接口单批最多提交多少条。 */
        const val HISTORY_DELETE_BATCH = 50

        /** 清空历史失败后的重试次数。 */
        const val HISTORY_CLEAR_ATTEMPTS = 3

        /** 相关作品接口最多尝试几个候选域名。 */
        const val RELATED_ATTEMPTS = 8

        /** 相关作品内存缓存条数。 */
        const val RELATED_CACHE_LIMIT = 16

        /** 作者名解析缓存条数。 */
        const val AUTHOR_CACHE_LIMIT = 300

        /** 作者作品结果缓存条数。 */
        const val AUTHOR_WORKS_CACHE_LIMIT = 8

        /** 作者作品每页请求条数。 */
        const val AUTHOR_WORKS_PAGE_SIZE = 50

        /** 作者作品默认请求页数。 */
        const val AUTHOR_WORKS_PAGES = 6

        /** 作者作品最大请求页数。 */
        const val AUTHOR_WORKS_PAGES_MAX = 6

        /** 作者作品单页请求尝试次数。 */
        const val AUTHOR_WORKS_PAGE_ATTEMPTS = 3

        /** 作者作品页重试间隔。 */
        const val AUTHOR_WORKS_PAGE_RETRY_MS = 300L

        /** 连续多少空页后停止继续补作者作品。 */
        const val AUTHOR_WORKS_EMPTY_PAGES = 2

        /** 作者作品按系列并发补查的并发数。 */
        const val AUTHOR_WORKS_FAMILY_FANOUT = 3

        /** 作者作品按系列补查的最大结果数。 */
        const val AUTHOR_WORKS_FAMILY_MAX = 12

        /** 出品方作品每页请求条数。 */
        const val PUBLISHER_PAGE_SIZE = 50

        /** 出品方作品默认请求页数。 */
        const val PUBLISHER_PAGES = 6

        /** 出品方身份缓存上限。 */
        const val PUBLISHER_UIDS_LIMIT = 96

        /** 出品方未命中缓存的有效期。 */
        const val PUBLISHER_MISS_TTL_MS = 600_000L

        /** 分类接口最多尝试次数。 */
        const val CATEGORY_ATTEMPTS = 8

        /** 分类 / 榜单首屏最多尝试次数。 */
        const val FIRST_PAGE_ATTEMPTS = 3

        /** 推荐接口最多尝试次数。 */
        const val RECOMMEND_ATTEMPTS = 3

        /** 搜索游标缓存最多保留多少个查询上下文。 */
        const val SEARCH_CURSOR_LIMIT = 100

        /** 单个关键词最大字符数。 */
        const val SEARCH_KEYWORD_MAX_CHARS = 80

        /** 单次搜索联想词最大返回条数。 */
        const val SUGGESTION_LIMIT = 20

        /** 热搜词最大返回条数。 */
        const val HOT_SEARCH_LIMIT = 30

        /** 搜索页热门搜索展示的标签/热词数量（至少 10 个）。 */
        const val HOT_SEARCH_COUNT = 15

        /** 官网搜索游标 / 已见集合缓存上限。 */
        const val SEARCH_CACHE_LIMIT = 8

        /** 官网搜索单次返回条数上限。 */
        const val WEB_SEARCH_RESULT_LIMIT = 30

        /** 单个内容响应体最大字节数，防止异常响应撑爆内存。 */
        const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024

        /** 播放模型最多尝试几个 TNC 候选域名。 */
        const val MODEL_HOST_ATTEMPTS = 3

        /** 播放地址专用 OkHttpClient 缓存上限。 */
        const val ADDRESS_CLIENT_CACHE_LIMIT = 8

        /** 播放模型预算分桶步长，减少相近预算生成过多客户端。 */
        const val MODEL_BUDGET_BUCKET_MS = 100L
    }

    /**
     * 账号快照、导入、手机号登录和设备自愈限制。
     */
    object Account {
        /** 账号快照 JSON 最大字节数。 */
        const val SNAPSHOT_MAX_BYTES = 512 * 1024

        /** 账号快照最长使用时间。 */
        const val SNAPSHOT_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1_000L

        /** 账号快照每一栏最多保存多少条。 */
        const val SNAPSHOT_MAX_ROWS = 200

        /** 账号快照里单部剧简介最多保留多少字符。 */
        const val SNAPSHOT_DESCRIPTION_CHARS = 400

        /** 导入账号参数页面允许上传的最大文件。 */
        const val IMPORT_MAX_BYTES = 512 * 1024

        /** 手机号最小位数。 */
        const val PHONE_MIN_DIGITS = 6

        /** 手机号最大位数。 */
        const val PHONE_MAX_DIGITS = 15

        /** 上行短信验证流程总窗口。 */
        const val MFA_WINDOW_MS = 10L * 60L * 1_000L

        /** 上行短信连续错误多少次后停止等待。 */
        const val UPSMS_ERROR_LIMIT = 4

        /** 上行短信最多允许多少轮 pending。 */
        const val UPSMS_PENDING_LIMIT = 6

        /** 电视端上行短信服务默认轮询次数。 */
        const val UPSMS_SERVER_POLLS = 5

        /** 电视端上行短信服务轮询间隔。 */
        const val UPSMS_SERVER_POLL_MS = 3_000L

    }

    /**
     * 封面 URL、内存缓存和磁盘缓存参数。
     */
    object Artwork {
        /** 封面请求固定宽度。 */
        const val URL_REQUEST_WIDTH = 640

        /** 封面解码宽度下限。 */
        const val URL_MIN_WIDTH = 160

        /** 封面解码宽度上限。 */
        const val URL_MAX_WIDTH = 640

        /** 封面宽度取整档位。 */
        const val URL_WIDTH_STEP = 80

        /** 封面长宽比下限，百分比。 */
        const val URL_MIN_ASPECT_PERCENT = 70

        /** 图片加载队列最多等待多少个任务。 */
        const val LOADER_MAX_PENDING = 320

        /** 图片网络并发请求上限。 */
        const val LOADER_MAX_REQUESTS = 16

        /** 图片连接池空闲连接上限。 */
        const val LOADER_MAX_IDLE_CONNECTIONS = 16

        /** 单张封面解码后允许的最大像素字节数。 */
        const val LOADER_MAX_DECODE_BYTES = 4 * 1024 * 1024

        /** 图片解码工作线程数。 */
        const val LOADER_WORKERS = 8

        /** 低于这个堆上限时按低内存设备处理。 */
        const val LOADER_HEAP_TIGHT_BYTES = 256L * 1024 * 1024

        /** 封面内存缓存占堆比例的低内存分支分母。 */
        const val LOADER_LOW_RAM_HEAP_DIVISOR = 5

        /** 封面内存缓存占堆比例的常规分支分母。 */
        const val LOADER_NORMAL_HEAP_DIVISOR = 3

        /** 低内存设备封面内存缓存下限。 */
        const val LOADER_LOW_RAM_FLOOR_BYTES = 8L * 1024 * 1024

        /** 常规设备封面内存缓存下限。 */
        const val LOADER_NORMAL_FLOOR_BYTES = 24L * 1024 * 1024

        /** 低内存设备封面内存缓存上限。 */
        const val LOADER_LOW_RAM_CEILING_BYTES = 32L * 1024 * 1024

        /** 常规设备封面内存缓存上限。 */
        const val LOADER_NORMAL_CEILING_BYTES = 192L * 1024 * 1024

        /** 封面解码最长边上限。 */
        const val LOADER_MAX_DECODE_DIMENSION = 1024

        /** 封面磁盘缓存单条上限。 */
        const val DISK_MAX_ENTRY_BYTES = 512 * 1024

        /** 封面磁盘缓存总字节上限。 */
        const val DISK_MAX_TOTAL_BYTES = 96L * 1024 * 1024

        /** 封面磁盘缓存条数上限。 */
        const val DISK_MAX_ENTRIES = 6_000

        /** 磁盘清理后的低水位比例。 */
        const val DISK_PRUNE_TARGET = 0.7

        /** 封面磁盘缓存有效期。 */
        const val DISK_TTL_MS = 30L * 24L * 60L * 60L * 1_000L
    }

    /**
     * 局域网发现、同步包和本地传输会话参数。
     */
    object Lan {
        /** 局域网同步会话默认有效期。 */
        const val DEFAULT_TTL_MS = 300_000L

        /** 发现其他设备的默认等待窗口。 */
        const val DISCOVERY_WINDOW_MS = 6_000L

        /** 同步包单个值最大字节数。 */
        const val MAX_VALUE_BYTES = 128 * 1024

        /** 同步包总字节数上限。 */
        const val MAX_TOTAL_BYTES = 512 * 1024

        /** 本机传输服务允许的最大上传字节数。 */
        const val TRANSFER_MAX_BYTES = 8 * 1024 * 1024

        /** 传输服务单次 socket 读写超时。 */
        const val TRANSFER_SOCKET_TIMEOUT_MS = 2_000

        /** 传输服务 accept 轮询超时。 */
        const val TRANSFER_ACCEPT_TIMEOUT_MS = 250

        /** 单个 HTTP 头最大长度。 */
        const val HEADER_LINE_MAX_BYTES = 8 * 1024

        /** 请求头总长度上限。 */
        const val HEADER_TOTAL_MAX_BYTES = 16 * 1024
    }

    /**
     * 推荐流的取页、重试、去重、预热和行为上报参数。
     */
    object Recommend {
        /** 推荐首屏目标条数。 */
        const val FIRST_LIMIT = 60

        /** 推荐后续页请求条数。 */
        const val PAGE_LIMIT = 20

        /** 单次加载最多连续处理多少页，防止空页链无限循环。 */
        const val MAX_PAGES_PER_LOAD = 12

        /** 列表已有内容时，补页连续遇到这么多重复页就先回到用户操作，稍后再补。 */
        const val MAX_APPEND_EMPTY_PAGES = 2

        /** 空页 / 游标停滞时最多重启几次推荐流。 */
        const val MAX_RESTARTS = 2

        /** 单次加载总请求上限，是所有重试分支的最后保险。 */
        const val MAX_REQUESTS_PER_LOAD = 24

        /** 游标达到这个深度后，首屏加载会主动重置一次流头。 */
        const val DEEP_CURSOR = 120

        /** 首屏最多等多久；超时后先展示手里已有内容。 */
        const val FIRST_BUDGET_MS = Network.REQUEST_TIMEOUT_MS

        /** 带过滤条件快速失败时，连续两次后关闭 filter_ids。 */
        const val QUICK_FILTER_FAILURE_MS = 1_500L

        /** 首屏至少尝试凑到多少条。 */
        const val MIN_ITEMS_PER_LOAD = 60

        /** 推荐流连续播放失败多少条后停止自动翻页。 */
        const val SKIP_LIMIT = 4

        /** 首屏 60 条时，剩余约三分之一（20 条）即开始预取下一页。 */
        const val PREFETCH_REMAINING = 20

        /** 当前卡片之后预留多少条，用于快速翻页和预取。 */
        const val LOOKAHEAD = PREFETCH_REMAINING

        /** 详情预取并发上限。 */
        const val DETAIL_PREFETCH_LIMIT = 3

        /** 推荐详情内存缓存条数。 */
        const val DETAIL_LIMIT = 8

        /** 非计费网络下最多预热多少个详情槽位。 */
        const val WARM_SLOTS = 2

        /** 计费网络下只保留一个详情预热槽位。 */
        const val WARM_SLOTS_METERED = 1

        /** 推荐卡片首帧稳定后，延迟多久批量预取播放模型。 */
        const val BATCH_MODEL_DELAY_MS = 3_000L

        /** 推荐页一次批量预取多少个播放链接。 */
        const val BATCH_MODEL_SIZE = 20

        /** 当前锚点消耗多少条后补充下一批播放链接。 */
        const val BATCH_MODEL_REPLENISH_AFTER = 10

        /** 推荐流后台补页延迟，避免和首屏播放抢带宽。 */
        const val FEED_DELAY_MS = 8_000L

        /** 推荐快照和详情缓存有效期。 */
        const val CACHE_TTL_MS = 30L * 60L * 1_000L

        /**
         * 信息流「滑回来接着看」的进度缓存有效期。
         *
         * 这份缓存只服务回看，不写 `Library` 历史；两小时足够覆盖一次连续刷剧，
         * 过期后仍按原来的冷启动路径走。
         */
        const val FEED_PROGRESS_TTL_MS = 2L * 60L * 60L * 1_000L

        /** 信息流回看进度最多保留多少部；一条只有几十字节。 */
        const val FEED_PROGRESS_MAX_ENTRIES = 64

        /** 推荐快照最多保存多少张卡片。 */
        const val CACHE_MAX_ITEMS = 60

        /** 曝光窗口最多记录多少条 id / 标题键。 */
        const val MARKS_LIMIT = 1_200

        /** 推荐取页回传的曝光窗口条数上限。 */
        const val FILTER_IDS_LIMIT = 540

        /** 兼容旧调用：按当前列表生成 filter_ids 时的条数上限。 */
        const val FILTER_IDS_SENT_LIMIT = 50

        /** 带过滤条件连续回空多少次后永久关闭该条件。 */
        const val FILTER_MISS_LIMIT = 2

        /** 推荐兴趣权重半衰期，单位天。 */
        const val TASTE_HALF_LIFE_DAYS = 14.0

        /** 停留低于这个时间算快速划走。 */
        const val QUICK_SWIPE_MS = 1_200L

        /** 停留达到这个时间算认真观看。 */
        const val WATCH_DWELL_MS = 6_000L

        /** 实际播放达到这个时间也算认真观看。 */
        const val WATCH_PLAY_MS = 5_000L

        /** 推荐曝光上报服务端未配置窗口时使用的默认批量时长。 */
        const val REPORT_DEFAULT_DURATION_MS = 10_000L
    }

    /**
     * 播放地址、缓存、预取、看门狗和进度保存参数。
     */
    object Playback {
        /**
         * 动态播放内核目录地址。
         *
         * 指向独立内核仓库 `HGTV-player-kernels` 的**最新 Release 资产**：
         * 每次 `tools/player-kernels/publish.sh` 都会把目录 JSON 与内核包一起发布，
         * 应用只认 `releases/latest/download/player-kernels.json`，不再读 main 分支。
         * 为空时设置页只显示内置内核与本机已安装内核；配置后，“可下载内核”会出现。
         * 目录格式见 `docs/播放内核架构与插件规范.md`。
         * 国内直连 raw.githubusercontent 不稳，统一走 gh-proxy.org 加速。
         */
        const val KERNEL_CATALOG_URL =
            "https://gh-proxy.org/https://github.com/pan8664716/HGTV-player-kernels/releases/latest/download/player-kernels.json"

        /** 视频索引缓存兜底寿命。 */
        const val INDEX_TTL_MS = 7L * 24L * 60L * 60L * 1_000L

        /** 播放缓存目录总大小上限。 */
        const val CACHE_MAX_BYTES = 48L * 1024L * 1024L

        /** 单份视频索引文件大小上限。 */
        const val INDEX_MAX_FILE_BYTES = 16L * 1024L * 1024L

        /** 内存中保留的索引对象数量。 */
        const val INDEX_MEMORY_LIMIT = 3

        /** 首块缓存文件最大字节数，Long 版本用于大小计算。 */
        const val HEAD_MAX_BYTES = 1024L * 1024L

        /** 首块缓存文件最大字节数，Int 版本用于数组长度校验。 */
        const val HEAD_MAX_BYTES_INT = 1024 * 1024

        /** 首帧只需要的前块大小。 */
        const val HEAD_CHUNK_BYTES = 512L * 1024L

        /**
         * 相邻剧集预热保留的原始视频字节数。
         *
         * 当前短剧 720P 的实际码率约 1～2Mbps，2.5MB 覆盖约 2～3 秒；
         * 这是内存预热上限，不改变首帧所需的 [HEAD_CHUNK_BYTES]。
         */
        const val WARM_BYTES = 2_500_000L

        /** 等待别处预热首块的上限，超时后自己发 Range。 */
        const val HEAD_WAIT_MS = 3_000L

        /** 播放数据源第一次读取大小。 */
        const val DATA_FIRST_CHUNK_BYTES = 512L * 1024L

        /** 播放数据源后续每次读取大小。 */
        const val DATA_BUFFER_CHUNK_BYTES = 512L * 1024L

        /**
         * 手机解密投屏的后续读取大小。
         *
         * 投屏链路解密在手机端完成，TV 只转发局域网明文；放大到 2MB 可减少
         * Range 往返次数，并与手机端下一集预取首块保持一致。
         */
        const val CAST_DATA_BUFFER_CHUNK_BYTES = 2L * 1024L * 1024L

        /** 两次播放模型请求之间的最小间隔。 */
        const val MODEL_SPACING_MS = 200L

        /** 播放器批量模型单次请求上限。 */
        const val PLAYER_MODEL_BATCH_LIMIT = 15

        /** 后台预加载模型单次请求上限。 */
        const val PRELOAD_MODEL_LIMIT = 15

        /** 播放模型内存缓存条数。 */
        const val MODEL_CACHE_LIMIT = 32

        /**
         * 播放模型内存缓存有效期。
         *
         * 模型里带的是短期签名地址；缓存太久会在起播时才撞 403，反而比重新取更慢。
         */
        const val MODEL_CACHE_TTL_MS = 2L * 60L * 60L * 1_000L

        /** 播放地址内存缓存条数。 */
        const val STREAM_CACHE_LIMIT = 8

        /** 播放地址缓存有效期；过期后重新取，避免旧地址把「秒开」拖成一次错误恢复。 */
        const val STREAM_CACHE_TTL_MS = 2L * 60L * 60L * 1_000L

        /** 单集弹幕最大条数。 */
        const val MAX_DANMAKU = 1_000

        /** 热弹幕单次请求条数。 */
        const val HOT_COMMENT_COUNT = 200

        /** 热弹幕时间窗口宽度。 */
        const val HOT_COMMENT_WINDOW_MS = 30_000L

        /** 热弹幕窗口缓存上限。 */
        const val MAX_HOT_COMMENT_WINDOWS = 40

        /** 热弹幕总量上限，防止异常响应造成过大内存占用。 */
        const val MAX_HOT_DANMAKU = 3_000

        /** 热弹幕请求最小节流间隔。 */
        const val HOT_COMMENT_THROTTLE_MS = 180L

        /** 距片尾多少毫秒算已看完。 */
        const val COMPLETE_TAIL_MS = 3_000L

        /** 播放进度落盘采样间隔。 */
        const val PROGRESS_SAVE_INTERVAL_MS = 15_000L

        /** 距片尾多少毫秒开始预取下一集。 */
        const val PREFETCH_WINDOW_MS = 30_000L

        /** READY 后多久仍无画面就判“有声音没画面”。 */
        const val WATCHDOG_NO_FRAME_MS = 15_000L

        /** 起播后多久仍未进入可播放状态就判缓冲卡死。 */
        const val WATCHDOG_STALL_MS = 90_000L

        /** 画面看门狗轮询间隔。 */
        const val WATCHDOG_TICK_MS = 3_000L

        /** 正式播放停帧检测轮询间隔。 */
        const val FRAME_STALL_TICK_MS = 4_000L

        /** 连续多久没有新帧算停帧。 */
        const val FRAME_STALL_MS = 12_000L

        /** 连续多久没有缓冲推进算缓冲卡死。 */
        const val BUFFER_STALL_MS = 30_000L

        /** 推荐页画面异常时允许的自动恢复次数。 */
        const val PICTURE_RECOVERY_LIMIT = 2

        /** 推荐页两次画面恢复之间的冷却时间。 */
        const val PICTURE_RECOVERY_COOLDOWN_MS = 20_000L

        /** 正式播放页画面异常时允许的自动恢复次数。 */
        const val FORMAL_PICTURE_RECOVERY_LIMIT = 1

        /** 正式播放页画面恢复冷却时间。 */
        const val FORMAL_PICTURE_RECOVERY_COOLDOWN_MS = 20_000L

        /** 电视相邻内容预加载最多同时保留多少个目标。 */
        const val PRELOAD_MAX_TARGETS = 5

        /** 手机播放器首帧后多久开始预取相邻集。 */
        const val PHONE_PREFETCH_START_MS = 2_000L

        /** 手机播放模型队列长度。 */
        const val PHONE_MODEL_QUEUE_SIZE = 14

        /** 手机横竖屏切换时控制层过渡时长。 */
        const val MODE_TRANSITION_MS = 220L

        /** PreparedSlot 中预热结果的有效期，刻意短于播放地址窗口。 */
        const val PREPARED_SLOT_TTL_MS = 120_000L

        /** 推荐页连续播放失败多少条后停止自动跳过。 */
        const val FAILURE_RECOMMEND_SKIP_LIMIT = 3

        /** 每集允许同档重建次数。 */
        const val SAME_REBUILD_LIMIT = 1

        /** 每集允许自动降档次数。 */
        const val QUALITY_DOWN_LIMIT = 2

        /** 每集允许手动重试归还次数。 */
        const val MANUAL_RETRY_LIMIT = 2

        /** 统一播放恢复：每个操作层最多实际发起 3 次。 */
        const val RECOVERY_ATTEMPTS = 3

        /** 稳定播放多久后视为新事件，重新获得分层恢复额度。 */
        const val RECOVERY_STABLE_MS = 5_000L

        /** 音频轨每集允许同档重建次数。 */
        const val AUDIO_REBUILD_LIMIT = 1

        /** 快进 / 快退设置的最小秒数。 */
        const val SEEK_MIN_SECONDS = 2

        /** 快进 / 快退设置的最大秒数。 */
        const val SEEK_MAX_SECONDS = 20

        /** 连续快进 / 快退的合并窗口。 */
        const val SEEK_MERGE_WINDOW_MS = 250L

        /** 片尾保护时间，避免提前触发自动连播。 */
        const val SEEK_TAIL_GUARD_MS = 500L

        /** 从第几次连续操作开始加速。 */
        const val SEEK_ACCEL_AFTER_TAPS = 5

        /** 连续操作加速倍数。 */
        const val SEEK_ACCEL_FACTOR = 3

        /** 电视队列项接回当前集的最多次数。 */
        const val TV_QUEUED_RECOVERY_LIMIT = 2

        /** 电视倍速滑杆停止多久后才提交到播放器。 */
        const val TV_SPEED_COMMIT_DELAY_MS = 500L

        /** 电视播放 HUD 进度条片尾保护时间。 */
        const val HUD_TAIL_GUARD_MS = 500L

        /** 手机换源时，旧播放器延迟多久关闭，避免 Surface 提前失效。 */
        const val PHONE_PREVIOUS_CLOSE_DELAY_MS = 1_000L

        /** 手机替换预热源时，旧对象延迟多久关闭。 */
        const val PHONE_REPLACE_CLOSE_DELAY_MS = 800L

        /**
         * 相邻内容滑动预取规则。
         */
        object Preload {
            /** 主方向窗口大小，包含当前项之后的完整预热深度。 */
            const val FORWARD_WINDOW = 3

            /** 反方向窗口大小，保证用户回看时也有准备。 */
            const val BACKWARD_WINDOW = 2

            /** 主方向前几项做完整预热。 */
            const val L1_DEPTH = 1

            /** 主方向前几项做元数据预热。 */
            const val L2_DEPTH = 2

            /** 两次切项间隔低于此值算一次快滑。 */
            const val FLING_PER_ITEM_MS = 500L

            /** 连续快滑多少次进入 FLING 模式。 */
            const val FLING_STREAK = 3

            /** 超过这个停留时间算慢滑或认真停留。 */
            const val SLOW_SLIDE_MS = 1_000L

            /** 滑回来多快算回看并提升预热等级。 */
            const val REVISIT_MS = 3_000L

            /** 停留多久把主方向目标提升到完整预热。 */
            const val DWELL_PROMOTE_MS = 600L

            /** 首帧后延迟多久开始相邻预取。 */
            const val FIRST_FRAME_DELAY_MS = 300L

            /** 缓冲不足让路后，隔多久重新检查。 */
            const val RETRY_DELAY_MS = 750L

            /** 快滑结束后停留多久确认预取。 */
            const val DWELL_DELAY_MS = 600L

            /** 手机端最多保留多少份完整预热。 */
            const val PHONE_MAX_FULL = 2

            /** 推荐页最多同时保留几台播放器：当前页 + 前后各一台。 */
            const val PHONE_PLAYER_POOL_SIZE = 3

            /** 低内存设备只保留当前页与主方向下一台，避免多解码器一起占图形内存。 */
            const val PHONE_LOW_RAM_PLAYER_POOL_SIZE = 2

            /** 离开推荐页后，空闲播放器延迟多久释放。 */
            const val PHONE_PLAYER_POOL_IDLE_RELEASE_MS = 20_000L

            /** 相邻页静音预渲染首帧的最长等待时间，超时后暂停等待用户滑入。 */
            const val PHONE_PRE_RENDER_TIMEOUT_MS = 1_200L

            /** 淘汰预热对象后延迟关闭的时间，等待旧 MediaSource 释放。 */
            const val PHONE_CLOSE_DELAY_MS = 1_000L
        }

        /**
         * 电视 ExoPlayer 缓冲档位。
         *
         * 首帧 EWMA 只用于下一次构建播放器，不会在播放中热切换缓冲参数。
         */
        object TvBuffer {
            /** 达到可播放状态所需的最小缓冲时间。 */
            const val DEFAULT_BUFFER_FOR_PLAYBACK_MS = 1_000

            /** 重缓冲后恢复播放所需的最小缓冲时间。 */
            const val DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_000

            /** 首帧耗时 EWMA 的旧值权重。 */
            const val EWMA_OLD_WEIGHT = 0.7f

            /** 首帧耗时 EWMA 的新值权重。 */
            const val EWMA_NEW_WEIGHT = 0.3f

            /** 首帧样本超过这个时间就丢弃，避免异常值污染档位。 */
            const val EWMA_SAMPLE_MAX_MS = 120_000L

            /** 首帧超过这个时间按慢网络档位构建播放器。 */
            const val SLOW_FIRST_FRAME_MS = 7_000L

            /** 首帧低于这个时间按快速设备档位构建播放器。 */
            const val FAST_FIRST_FRAME_MAX_MS = 3_000L

            /** 低配电视最小缓冲。 */
            const val LOW_END_MIN_BUFFER_MS = 30_000

            /** 低配电视最大缓冲。 */
            const val LOW_END_MAX_BUFFER_MS = 60_000

            /** 低配电视字节保护上限。 */
            const val LOW_END_TARGET_BYTES = 16 * 1024 * 1024

            /** 慢网络最小缓冲。 */
            const val SLOW_MIN_BUFFER_MS = 30_000

            /** 慢网络最大缓冲。 */
            const val SLOW_MAX_BUFFER_MS = 90_000

            /** 慢网络字节保护上限。 */
            const val SLOW_TARGET_BYTES = 24 * 1024 * 1024

            /** 快速设备最小缓冲。 */
            const val FAST_MIN_BUFFER_MS = 10_000

            /** 快速设备最大缓冲。 */
            const val FAST_MAX_BUFFER_MS = 30_000

            /** 快速设备字节保护上限。 */
            const val FAST_TARGET_BYTES = 16 * 1024 * 1024

            /** 均衡档最小缓冲。 */
            const val BALANCED_MIN_BUFFER_MS = 20_000

            /** 均衡档最大缓冲。 */
            const val BALANCED_MAX_BUFFER_MS = 60_000

            /** 均衡档字节保护上限。 */
            const val BALANCED_TARGET_BYTES = 24 * 1024 * 1024
        }
    }

    /**
     * 本机书库、备份和设置默认值。
     */
    object Library {
        /** 本机备份 JSON 最大字节数。 */
        const val BACKUP_MAX_BYTES = 2 * 1024 * 1024

        /** 局域网传输会话最长有效期。 */
        const val TRANSFER_MAX_TTL_MS = 24L * 60L * 60L * 1_000L

        /** 首页榜单快照最长使用时间。 */
        const val HOME_CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1_000L

        /** 首页每个剧架最多缓存多少张卡片。 */
        const val HOME_CACHE_MAX_ITEMS = 30

        /** 播放设置面板自动收起的最小秒数。 */
        const val PLAYER_PANEL_TIMEOUT_MIN_SECONDS = 2

        /** 播放设置面板自动收起的最大秒数。 */
        const val PLAYER_PANEL_TIMEOUT_MAX_SECONDS = 15

        /** 播放设置面板自动收起的出厂默认秒数。 */
        const val PLAYER_PANEL_TIMEOUT_DEFAULT_SECONDS = 6

        /** 本机收藏列表上限。 */
        const val FAVORITES_LIMIT = 500

        /** 稍后观看列表上限。 */
        const val LATER_LIMIT = 100

        /** 本机历史记录上限。 */
        const val HISTORY_LIMIT = 200

        /** 隐藏剧集记录上限。 */
        const val HIDDEN_LIMIT = 500

        /** 搜索历史上限。 */
        const val SEARCH_HISTORY_LIMIT = 20

        /** 单条搜索历史允许的最大字符数。 */
        const val SEARCH_QUERY_MAX_CHARS = 80

        /** 历史删除墓碑上限。 */
        const val HISTORY_DELETED_LIMIT = 500

        /** 已看完集合上限。 */
        const val WATCHED_LIMIT = 500

        /** 写队列默认防抖时间。 */
        const val WRITE_QUEUE_DELAY_MS = 250L

        /** 写队列失败后的重试次数。 */
        const val WRITE_QUEUE_RETRIES = 2

        /** 写队列失败重试延迟。 */
        const val WRITE_QUEUE_RETRY_DELAY_MS = 1_000L
    }

    /**
     * 弹幕聚合、突出显示、绘制窗口和低配 Surface 参数。
     */
    object Danmaku {
        /** 相同内容停发超过这个时间后重新开始计数。 */
        const val REPEAT_WINDOW_MS = 20_000L

        /** 聚合功能允许的最小重复条数。 */
        const val MERGE_MIN_COUNT = 2

        /** 聚合功能允许的最大重复条数。 */
        const val MERGE_MAX_COUNT = 10

        /** 进入中央突出显示所需的最小重复条数。 */
        const val HIGHLIGHT_MIN_COUNT = 2

        /** 中央突出显示最多同时占用几个槽位。 */
        const val HIGHLIGHT_MAX_SLOTS = 3

        /** 中央突出显示的最短停留时间。 */
        const val HIGHLIGHT_MIN_DWELL_MS = 7_000L

        /** 弹幕字号缩放下限。 */
        const val SCALE_MIN = 0.6f

        /** 弹幕字号缩放上限。 */
        const val SCALE_MAX = 2f

        /** 弹幕字号滑动步长。 */
        const val SCALE_STEP = 0.1f

        /** 弹幕透明度下限。 */
        const val ALPHA_MIN = 0.2f

        /** 弹幕透明度上限。 */
        const val ALPHA_MAX = 1f

        /** 弹幕透明度滑动步长。 */
        const val ALPHA_STEP = 0.1f

        /** 一条滚动弹幕横穿屏幕的基础时长，单位秒。 */
        const val BASE_SCROLL_SECONDS = 6f

        /** 弹幕层底部避让高度。 */
        const val BOTTOM_INSET_DP = 120

        /** 文字弹幕之间的横向安全间距系数。 */
        const val LANE_GAP_TEXT = 1.5f

        /** 轨道之间的纵向安全间距系数。 */
        const val LANE_GAP_VERTICAL = 0.35f

        /** 轨道最小纵向间距。 */
        const val LANE_MIN_GAP_DP = 12

        /** 单帧延迟排程的最大补偿时间。 */
        const val MAX_DELAY_MS = 4_000L

        /** 中央突出弹幕相对普通弹幕的放大倍数。 */
        const val HIGHLIGHT_SCALE = 1.25f

        /** 中央突出弹幕背景留白。 */
        const val HIGHLIGHT_PAD_DP = 13

        /** 计数达到多少后使用满格视觉。 */
        const val HIGHLIGHT_COUNTER_FULL_COUNT = 40

        /** 计数徽标最大放大倍数。 */
        const val HIGHLIGHT_COUNTER_MAX_SCALE = 1.4f

        /** 计数徽标温热状态颜色。 */
        const val HIGHLIGHT_COUNTER_WARM_COLOR = 0xFFFFC857.toInt()

        /** 计数徽标高热状态颜色。 */
        const val HIGHLIGHT_COUNTER_HOT_COLOR = 0xFFFF5722.toInt()

        /** 计数达到多少后开始脉冲。 */
        const val HIGHLIGHT_COUNTER_PULSE_MIN_COUNT = 20

        /** 计数脉冲时长。 */
        const val HIGHLIGHT_COUNTER_PULSE_DURATION_MS = 420L

        /** 计数脉冲最大放大倍数。 */
        const val HIGHLIGHT_COUNTER_PULSE_MAX_SCALE = 1.6f

        /**
         * 弹幕精灵图提前加载窗口。
         *
         * 图集只备「屏上 + 未来这么久」的文字。原值 60 秒要求图集把整屏未来一分钟的内容
         * 全部画进一张位图，图集因此必须做到 2048×1024（8MB）；收紧到 3 秒后
         * 1280×768 就够，内存直接省一半以上。
         */
        const val SPRITE_AHEAD_MS = 3_000L

        /** 精灵图刷新间隔：只在屏上有文字缺图时才真正重建。 */
        const val SPRITE_REFRESH_MS = 1_000L

        /** 播放时钟回拨容忍时间。 */
        const val SEEK_BACK_TOLERANCE_MS = 250L

        /** 弹幕行对象池上限。 */
        const val LINE_POOL_LIMIT = 256

        /** 低配设备弹幕 Surface 最大宽度。 */
        const val LOW_END_SURFACE_MAX_WIDTH = 1_280

        /** 低配设备弹幕 Surface 最大高度。 */
        const val LOW_END_SURFACE_MAX_HEIGHT = 720
    }

    /**
     * 页面结构：有哪些入口、栏目和分页，以及它们默认的展示顺序。
     *
     * 这里只放稳定 key 与顺序；中文文案仍由各端资源映射，避免配置层承担本地化。
     */
    object Navigation {
        /** 顶部导航可隐藏入口顺序。 */
        val NAV_KEYS = listOf("recommend", "search", "category", "rank", "profile")

        /** 手机底部主导航顺序，也是「打开应用进入」的可选页面。 */
        val PHONE_TAB_KEYS = listOf("recommend", "category", "rank", "mine")

        /** 手机默认打开首页。 */
        const val PHONE_LAUNCH_TAB_DEFAULT = "recommend"

        /** 启动页把已落盘的手机启动页面传给主界面。 */
        const val PHONE_LAUNCH_TAB_EXTRA = "phone_launch_tab"

        /** 首页栏目默认顺序：本机三栏 + 八个榜单。 */
        val HOME_COLUMN_KEYS = listOf(
            "history",
            "favorites",
            "later",
            "rank-recommend",
            "rank-hot",
            "rank-subscribe",
            "rank-new-release",
            "rank-hot-search",
            "rank-chase",
            "rank-must-watch",
            "rank-followed",
        )

        /** 榜单页顶部芯片顺序。 */
        val RANK_NAV_ORDER = listOf(
            "recommend",
            "hot",
            "subscribe",
            "new-release",
            "hot-search",
            "chase",
            "must-watch",
            "followed",
        )

        /** 「我的」账号侧栏目顺序。 */
        val ACCOUNT_TAB_KEYS = listOf("history", "favorites", "likes", "reserves")

        /** 未登录时账号登录方式顺序。 */
        val ACCOUNT_LOGIN_MODE_KEYS = listOf("qr", "phone")

        /** 设置页四大分页顺序。 */
        val SETTINGS_PAGE_LABELS = listOf("播放交互", "外观导航", "内容推荐", "系统高级")

        /** 播放画面左上角信息项顺序。 */
        val PLAY_INFO_KEYS = listOf("title", "episode", "speed", "clock")
    }

    /**
     * 共享设置列表的项与顺序。
     *
     * 删除某一项即从对应设置页隐藏；调整顺序即改变页面渲染顺序。Section 也作为一项参与排序。
     */
    object Settings {
        /** 播放页设置项顺序。 */
        val PLAYBACK_ORDER = listOf(
            "section:播放",
            "playback.quality",
            "playback.speed",
            "playback.frame",
            "playback.decoder",
            "playback.scale",
            "section:弹幕",
            "danmaku.mode",
            "danmaku.speed",
            "danmaku.merge",
            "danmaku.effects",
            "danmaku.merge.min",
            "danmaku.scale",
            "danmaku.alpha",
        )

        /** 外观与布局设置项顺序。 */
        val APPEARANCE_ORDER = listOf(
            "section:外观与布局",
            "appearance.launchTab",
            "theme-grid",
            "layout.columns",
            "recommend.swipe",
        )

        /** 内容推荐设置项顺序。 */
        val RECOMMEND_ORDER = listOf(
            "section:内容推荐",
            "recommend.gender",
            "search.source",
        )

        /** 系统高级设置项顺序。 */
        val SYSTEM_ORDER = listOf(
            "section:系统高级",
            "system.deviceForm",
            "system.lanSync",
            "system.export",
            "system.import",
            "system.restoreDefaults",
            "system.reset",
            "system.debug",
            "system.reduceAnim",
        )
    }

    /**
     * 页面交互时长、登录轮询、账号刷新和调试面板节奏。
     */
    object Ui {
        /** 电视 Toast 显示时长。 */
        const val TOAST_MS = 1_900L

        /** Toast 淡入淡出时长。 */
        const val TOAST_FADE_MS = 120L

        /** Toast 距屏幕底部距离。 */
        const val TOAST_MARGIN_DP = 34

        /** 弹窗关闭淡出时长，避免电视上整屏亮度瞬跳。 */
        const val DIALOG_EXIT_FADE_MS = 120L

        /** 手机底部导航同一格连点判定窗口。 */
        const val TAB_DOUBLE_TAP_MS = 320L

        /** 手机主界面两次返回退出的判定窗口。 */
        const val EXIT_DOUBLE_BACK_MS = 2_000L

        /** 上行短信验证码自动确认轮询间隔。 */
        const val UPSMS_POLL_MS = 4_000L

        /** 上行短信页首次确认前的等待时间。 */
        const val UPSMS_FIRST_POLL_MS = 8_000L

        /** 扫码失败后的重试间隔。 */
        const val QR_FAILURE_RETRY_MS = 3_000L

        /** 二维码长时间未确认时，刷新轮询间隔相对正常轮询的倍数。 */
        const val QR_REFRESH_POLL_MULTIPLIER = 4

        /** 账号数据拉取失败后的自动重试间隔。 */
        const val ACCOUNT_RETRY_MS = 4_000L

        /** 账号数据自动重试次数。 */
        const val ACCOUNT_RETRIES = 2

        /** 账号数据缓存新鲜期。 */
        const val ACCOUNT_FRESH_MS = 60_000L

        /** 播放器在两个页面之间交接时，禁止暂停的保护窗口。 */
        const val HANDOFF_WINDOW_MS = 3_000L

        /** 推荐流片尾推进的防重入标记有效期。 */
        const val ADVANCE_GUARD_MS = 5_000L

        /** 队列项距片尾多近时允许接回当前集。 */
        const val QUEUED_NEAR_END_MS = 2_000L

        /** 同一队列项最多允许接回几次。 */
        const val QUEUED_RECOVER_LIMIT = 1

        /** 首页首屏同步构建的剧架数。 */
        const val HOME_FIRST_BATCH = 1

        /** 首页首屏同步构建的卡片数。 */
        const val HOME_FIRST_CARDS = 1

        /** 首页后续剧架每批构建的帧预算。 */
        const val HOME_BATCH_BUDGET_MS = 6L

        /** 低内存设备首页后续剧架的帧预算。 */
        const val HOME_BATCH_BUDGET_LOW_RAM_MS = 3L

        /** 首页每个剧架一屏显示条数。 */
        const val HOME_SHELF_SIZE = 10

        /** “我的”页头像直径。 */
        const val PROFILE_AVATAR_DP = 40

        /** 电视卡片默认列数；与手机横屏的 5 列对齐。 */
        const val GRID_COLUMNS_DEFAULT = 5

        /** 电视网格预取窗口半径。 */
        const val PREFETCH_ROWS = 12

        /** 电视扫码登录二维码边长。 */
        const val QR_LOGIN_SIZE_DP = 250

        /** 手机 Pager 平滑滚动基础时长。 */
        const val PAGER_BASE_DURATION_MS = 300f

        /** 手机 Pager 平滑滚动最大时长。 */
        const val PAGER_MAX_DURATION_MS = 2_000L

        /** 调试面板正常刷新间隔。 */
        const val DEBUG_TICK_MS = 1_000L

        /** 调试面板内容无变化时的第一档退避间隔。 */
        const val DEBUG_TICK_IDLE_MS = 2_000L

        /** 调试面板长时间无变化时的第二档退避间隔。 */
        const val DEBUG_TICK_SLOW_MS = 5_000L

        /** 连续多少轮无变化后进入第一档退避。 */
        const val DEBUG_IDLE_BACKOFF = 3

        /** 连续多少轮无变化后进入第二档退避。 */
        const val DEBUG_IDLE_DEEP = 8

        /** 调试面板系统状态缓存时间。 */
        const val DEBUG_ENV_TTL_MS = 5_000L

        /**
         * 三端统一壳层设计令牌（对应 `docs/架构改造-壳应用UI设计规范.md`）。
         *
         * 所有 dp / sp 语义档位集中在 `AppConfig.Ui` 下，便于全局统一调优。
         */
        object Shell {
            const val TV_SPACING_PAGE = 32
            const val TV_SPACING_SECTION = TV_SPACING_PAGE
            const val TV_SPACING_GAP = 16
            const val TV_SPACING_CARD = 12
            const val TV_TYPE_DISPLAY = 32f
            const val TV_TYPE_TITLE = 22f
            const val TV_TYPE_BODY = 16f
            const val TV_TYPE_CAPTION = 14f
            const val TV_MIN_TOUCH_TARGET = 48
            const val TV_MIN_FOCUS_TARGET = TV_MIN_TOUCH_TARGET
            const val TV_CARD_RADIUS = 12
            const val TV_DIALOG_RADIUS = TV_CARD_RADIUS

            const val PHONE_PORTRAIT_SPACING_PAGE = 16
            const val PHONE_PORTRAIT_SPACING_SECTION = 24
            const val PHONE_PORTRAIT_SPACING_GAP = 8
            const val PHONE_PORTRAIT_SPACING_CARD = PHONE_PORTRAIT_SPACING_GAP
            const val PHONE_TYPE_DISPLAY = 24f
            const val PHONE_TYPE_TITLE = 18f
            const val PHONE_TYPE_BODY = 14f
            const val PHONE_TYPE_CAPTION = 12f
            const val PHONE_MIN_TOUCH_TARGET = 44
            const val PHONE_MIN_FOCUS_TARGET = PHONE_MIN_TOUCH_TARGET
            const val PHONE_PORTRAIT_CARD_RADIUS = 8
            const val PHONE_DIALOG_RADIUS = 16

            const val PHONE_LANDSCAPE_SPACING_PAGE = PHONE_PORTRAIT_SPACING_SECTION
            const val PHONE_LANDSCAPE_SPACING_SECTION = PHONE_PORTRAIT_SPACING_SECTION
            const val PHONE_LANDSCAPE_SPACING_GAP = 12
            const val PHONE_LANDSCAPE_SPACING_CARD = PHONE_LANDSCAPE_SPACING_GAP
            const val PHONE_LANDSCAPE_CARD_RADIUS = 12

            /** 全局三点加载动画画布尺寸与提示字号。 */
            const val LOADING_DOTS_WIDTH_DP = 64
            const val LOADING_DOTS_HEIGHT_DP = 18
            const val LOADING_DOTS_LABEL_SP = 14f
            const val LOADING_DOTS_LABEL_GAP_DP = 6f
            const val LOADING_DOTS_LABEL_PAD_H_DP = 16f
            const val LOADING_DOTS_DOT_GAP_DP = 12f
            const val LOADING_DOTS_DOT_RADIUS_DP = 3.2f
        }

        /**
         * 手机 / 平板的几何参数。
         */
        object Phone {
            /** 统一间距阶梯（XS / SM / MD / LG / XL），同时复用于页边距、卡片间距与底栏留白。 */
            const val GAP_XS_DP = 4f
            const val GAP_SM_DP = 6f
            const val GAP_MD_DP = 8f
            const val GAP_LG_DP = 12f
            const val GAP_XL_DP = 16f

            /** 海报卡之间横纵间距；柔光带已提供分界，默认贴合。 */
            const val POSTER_GAP_DP = 0f

            /** 常见系统栏兜底与页面底部防遮挡留白。 */
            const val STATUS_BAR_FALLBACK_DP = 24
            const val BOTTOM_CLEARANCE_DP = 32

            /** 标准行/按钮/输入框高度（竖屏 / 横屏）。 */
            const val ROW_HEIGHT_DP = 44f
            const val ROW_HEIGHT_LANDSCAPE_DP = 36f

            /** 芯片/模式切换标签高度（竖屏 / 横屏）。 */
            const val CHIP_HEIGHT_DP = 32f
            const val CHIP_HEIGHT_LANDSCAPE_DP = 28f

            /** 顶栏主行高度（竖屏 / 横屏）。 */
            const val HEADER_HEIGHT_DP = 40f
            const val HEADER_HEIGHT_LANDSCAPE_DP = 32f

            /** 频道 chip 行高。 */
            const val CHIP_ROW_DP = 45f

            /** 剧场卡片宽度。 */
            const val POSTER_WIDTH_DP = 293f

            /** 播放页右侧操作项高度。 */
            const val ACTION_ITEM_DP = 65f

            /** 柔光带三档：紧凑控件 / 行动卡 / 标准控件与卡片 / 大面板与弹窗。 */
            const val SOFT_BAND_COMPACT_DP = 2.5f
            const val SOFT_BAND_ACTION_DP = 3.5f
            const val SOFT_BAND_DP = 5f
            const val SOFT_BAND_LARGE_DP = 8f

            /** 圆角阶梯：极小 / 小圆角 / 芯片 / 行动卡 / 卡片面板 / 弹窗 / 底部抽屉 / 胶囊。 */
            const val RADIUS_XS_DP = 4
            const val RADIUS_SM_DP = 8f
            const val RADIUS_CHIP_DP = 10f
            const val RADIUS_ACTION_CARD_DP = 12f
            const val RADIUS_CARD_DP = 14f
            const val RADIUS_DIALOG_DP = 22f
            const val RADIUS_SHEET_DP = 24f
            const val RADIUS_PILL_DP = 26f

            /** 进度条轨道高度。 */
            const val TRACK_HEIGHT_DP = 3f

            /** 竖屏底部导航高度。 */
            const val TAB_BAR_DP = 36f

            /** 横屏沉浸时底部导航高度。 */
            const val TAB_BAR_LANDSCAPE_DP = 26f

            /** 统一字号阶梯（竖屏 / 横屏；横屏与竖屏共用同一字阶值以保持单点定义）。 */
            const val TEXT_TINY_DP = 9f
            const val TEXT_DEBUG_OVERLAY_DP = 9.5f
            const val TEXT_MICRO_LANDSCAPE_DP = 10f
            const val TEXT_MICRO_DP = 11f
            const val TEXT_CAPTION_DP = 12f
            const val TEXT_CAPTION_LANDSCAPE_DP = TEXT_MICRO_DP
            const val TEXT_BODY_SM_DP = 13f
            const val TEXT_SUBTITLE_LANDSCAPE_DP = TEXT_BODY_SM_DP
            const val TEXT_BODY_DP = 14f
            const val TEXT_BODY_LANDSCAPE_DP = 12.5f
            const val TEXT_TITLE_LANDSCAPE_DP = TEXT_BODY_DP
            const val TEXT_SUBTITLE_DP = 15f
            const val TEXT_HEADING_SM_DP = 16f
            const val TEXT_DISPLAY_LANDSCAPE_DP = TEXT_HEADING_SM_DP
            const val TEXT_TITLE_DP = 17f
            const val TEXT_DETAIL_TITLE_DP = 18f
            const val TEXT_DISPLAY_DP = 20f
            const val TEXT_AVATAR_DP = 22f

            /** 常规卡片宽度。 */
            const val CARD_WIDTH_DP = 116

            /** 紧凑卡片宽度。 */
            const val CARD_COMPACT_WIDTH_DP = 84

            /** 海报卡内容内缩：封面直接占满卡宽。 */
            const val POSTER_INSET_DP = 0

            /** 海报卡基准宽度（用于字号缩放比计算）。 */
            const val POSTER_REF_WIDTH_DP = 94f

            /** 海报卡柔光带宽度；相邻两卡合计 4dp，仍是可见分界。 */
            const val POSTER_SOFT_BAND_DP = 2

            /** 海报角标文字缩放。 */
            const val POSTER_BADGE_TEXT_SCALE = .78f

            /** 海报标题文字缩放。 */
            const val POSTER_TITLE_TEXT_SCALE = .85f

            /** 竖屏视频操作栏高度。 */
            const val VIDEO_ACTION_BAR_DP = 26

            /** 手机端全局字阶曲线与基线系数。 */
            const val TYPE_AXIS = 15f
            const val TYPE_COMPRESS = .75f
            const val TEXT_SCALE = .5f

            /** 手机端细粒度内边距与图标尺寸。 */
            const val PAD_1_DP = 1
            const val PAD_2_DP = 2
            const val PAD_3_DP = 3
            const val PAD_5_DP = 5
            const val PAD_7_DP = 7
            const val PAD_9_DP = 9
            const val PAD_10_DP = 10
            const val PAD_11_DP = 11
            const val PAD_14_DP = 14
            const val PAD_18_DP = 18
            const val PAD_22_DP = 22
            const val PAD_24_DP = 24
            const val PAD_40_DP = 40
            const val SEARCH_BAR_ICON_DP = 15

            /** 手机端播放页组件尺寸。 */
            object Player {
                const val SIDE_TOUCH_WIDTH_DP = 28
                const val SIDE_ICON_SIZE_DP = 11
                const val SIDE_PROGRESS_WIDTH_DP = 3
                const val SIDE_PROGRESS_HEIGHT_DP = 88
                const val SIDE_PROGRESS_OFFSET_DP = 17
                const val CENTER_PLAY_BOX_DP = 36
                const val CENTER_PLAY_ICON_DP = 18
                const val CENTER_PAUSE_BOX_DP = 48
                const val CENTER_PAUSE_ICON_DP = 24
                const val PROGRESS_ROW_HEIGHT_DP = 18
                const val ACTION_ICON_DP = 20
                const val WATCH_ICON_DP = 11
                const val WATCH_DOT_DP = 10
                const val WATCH_LOCK_DP = 12
                const val FULLSCREEN_PILL_TOP_DP = 200
                const val LANDSCAPE_MORE_TOP_OFFSET_DP = 32
                const val LANDSCAPE_MORE_ICON_DP = 18
                const val LANDSCAPE_MORE_BOX_DP = 24
                const val TRANSPORT_BOX_DP = 20
                const val TRANSPORT_ICON_DP = 10
                const val TRANSPORT_PLAY_BOX_DP = 24
                const val TRANSPORT_PLAY_ICON_DP = 12
                const val RECOVERY_PRIMARY_BTN_HEIGHT_DP = 42
                const val RECOVERY_SECONDARY_BTN_HEIGHT_DP = 40
                const val EPISODE_CELL_10COL_HEIGHT_DP = 28
                const val EPISODE_CELL_COMPACT_HEIGHT_DP = 30
                const val EPISODE_CELL_PORTRAIT_HEIGHT_DP = 32
                const val EPISODE_TV_CHIP_MIN_H_DP = 22
                const val EPISODE_TV_CHIP_RADIUS_DP = 11f
                const val EPISODE_TV_MIN_HEIGHT_DP = 16
                const val EPISODE_TV_MAX_HEIGHT_DP = 30
                const val LANDSCAPE_CHIP_HEIGHT_DP = 20
                const val LANDSCAPE_CHIP_MIN_WIDTH_DP = 40
                const val LANDSCAPE_CHIP_RADIUS_DP = EPISODE_TV_CHIP_RADIUS_DP
            }

            /** 手机端详情页组件尺寸。 */
            object Detail {
                const val HEAD_HEIGHT_DP = 168
                const val COVER_WIDTH_DP = 112
                const val COVER_LANDSCAPE_WIDTH_DP = 108
                const val COVER_LANDSCAPE_HEIGHT_DP = 156
                const val COVER_LOAD_WIDTH_DP = 118
                const val COVER_LOAD_HEIGHT_DP = HEAD_HEIGHT_DP
                const val META_MIN_HEIGHT_DP = 21
                const val AUTHOR_AVATAR_DP = 34
                const val AUTHOR_AVATAR_RADIUS_DP = 17f
                const val ACTION_LANDSCAPE_HEIGHT_DP = 34
                const val ACTION_ICON_DP = 16
                const val ACTION_LANDSCAPE_ICON_DP = 14
            }

            /** 手机端插件自定义界面与区块尺寸。 */
            object PluginPage {
                const val BANNER_COVER_WIDTH_DP = 72
                const val BANNER_COVER_HEIGHT_DP = 96
                const val EMPTY_PAD_V_DP = 36
                const val MIN_GRID_WIDTH_DP = 200
                const val MIN_CARD_WIDTH_DP = 80
            }

            /** 手机端账号与「我的」顶栏控件尺寸。 */
            object Account {
                const val PROFILE_AVATAR_SIZE_DP = 56
                const val PROFILE_AVATAR_RADIUS_DP = RADIUS_PILL_DP
                const val LINK_BOX_DP = 26
                const val LINK_BOX_COMPACT_DP = 22
                const val LINK_ICON_DP = 12
                const val LINK_ICON_COMPACT_DP = 10
                const val LINK_SWITCH_TRACK_HEIGHT_DP = 16
                const val LINK_PROGRESS_BAR_HEIGHT_DP = 22
                const val LINK_PROGRESS_BAR_LANDSCAPE_HEIGHT_DP = 18
                const val LINK_TIME_LABEL_WIDTH_DP = 36
                const val LINK_SEEK_END_MARGIN_DP = 7.5f
                const val LINK_RING_RADIUS_DP = 4.5f
                const val LINK_RING_STROKE_DP = 1.8f
                const val LINK_CHIP_ROW_DP = 26
                const val LINK_CHIP_ROW_LANDSCAPE_DP = 22
                const val FIELD_DIVIDER_HEIGHT_DP = 18
                const val LANDSCAPE_CARD_WIDTH_DP = 360
                const val LINK_CARD_MAX_WIDTH_DP = LANDSCAPE_CARD_WIDTH_DP
                const val LANDSCAPE_MARGIN_DP = 40
                const val LANDSCAPE_MIN_AVAILABLE_DP = 220
                const val LANDSCAPE_MIN_CARD_DP = 200
                const val QR_LANDSCAPE_MAX_DP = 120
                const val QR_LANDSCAPE_MIN_DP = 72
                const val QR_PORTRAIT_MAX_DP = 220
                const val QR_PORTRAIT_MIN_DP = 120
            }

            /** 手机端弹窗与浮层尺寸。 */
            object Sheet {
                const val HEADER_ROW_HEIGHT_DP = 34
                const val MIN_BODY_HEIGHT_DP = 96
                const val SWIPE_REFRESH_DISTANCE_DP = 64
                const val FEED_EMPTY_PAD_V_DP = 60
                const val FEED_LOADING_HEIGHT_DP = 120
                const val DIALOG_MIN_BODY_HEIGHT_DP = 48
                const val DIALOG_SCROLL_MARGIN_DP = 64
                const val LINK_MAX_HEIGHT_DP = 500
                const val LINK_MIN_HEIGHT_DP = 260
                const val LINK_MAX_WIDTH_DP = 560
            }
        }

        /**
         * 电视 1280×720 设计画布上的几何参数。
         */
        object Tv {
            /** 微圆角（横幅封面、浮层提示）。 */
            const val RADIUS_SM = 8

            /** 海报圆角。 */
            const val RADIUS_POSTER = 16

            /** 卡片圆角（同时复用于焦点外环圆角）。 */
            const val RADIUS_CARD = 20

            /** 胶囊圆角。 */
            const val RADIUS_PILL = 999

            /** 模态框与登录卡圆角。 */
            const val RADIUS_DIALOG = 32

            /** 弹窗面板圆角。 */
            const val RADIUS_DIALOG_PANEL = 30

            /** 弹窗宽度。 */
            const val DIALOG_WIDTH = 472

            /** 弹窗副标题与选项字号（主标题与输入字号复用 [TEXT_HEADING]）。 */
            const val DIALOG_SUB_TEXT = 12.5f
            const val DIALOG_ITEM_TEXT = 19f

            /** 弹窗缩略图尺寸与圆角。 */
            const val DIALOG_THUMB_WIDTH = 96
            const val DIALOG_THUMB_HEIGHT = 60
            const val DIALOG_THUMB_RADIUS = 30

            /** 弹窗选项行几何。 */
            const val DIALOG_ITEM_HEIGHT = 62
            const val DIALOG_ITEM_PAD = 30
            const val DIALOG_ITEM_ICON = 22
            const val DIALOG_ITEM_ICON_GAP = 15
            const val DIALOG_ITEM_GAP = 11

            /** 登录卡宽度与底部内边距（顶部内边距复用 [PAD_28]）。 */
            const val LOGIN_CARD_WIDTH = 680
            const val LOGIN_PAD_SIDE = 44
            const val LOGIN_PAD_BOTTOM = 26

            /** 登录主标题与英雄按钮字号（其余档位复用 [TEXT_TITLE]..[TEXT_BADGE]）。 */
            const val LOGIN_TITLE_TEXT = 30f
            const val BUTTON_TEXT_HERO = 17f

            /** TV 通用字阶。 */
            const val TEXT_TITLE = 22f
            const val TEXT_HEADING = 20f
            const val TEXT_SUBHEAD = 18f
            const val TEXT_BODY = 16f
            const val TEXT_SUB = 15f
            const val TEXT_CAPTION = 14f
            const val TEXT_META = 13f
            const val TEXT_BADGE = 12f

            /** TV 页面安全边距（内容区、选集网格、播放器浮层共用）与通用间距阶梯。 */
            const val PAGE_SIDE_PAD = 78
            const val GAP_TIGHT = 8
            const val GAP_INLINE = 12
            const val GAP_BLOCK = 16
            const val GAP_GROUP = 24

            /** TV 细粒度内边距与详情 / 横幅尺寸。 */
            const val PAD_1 = 1
            const val PAD_XXS = 2
            const val PAD_XS = 4
            const val PAD_SM = 6
            const val PAD_10 = 10
            const val PAD_LG = 14
            const val PAD_XL = 18
            const val PAD_20 = 20
            const val PAD_28 = 28
            const val PAD_56 = 56
            const val DETAIL_AUTHOR_AVATAR = 52
            const val DETAIL_POSTER_HEIGHT = 240
            const val DETAIL_POSTER_MIN = 60
            const val DETAIL_HERO_GAP = 44
            const val BANNER_COVER_WIDTH = 84
            const val BANNER_COVER_HEIGHT = 112

            /** TV 首页 / 列表 / 播放器扩展尺寸。 */
            const val NAV_DOT_SIZE = 6
            const val NAV_DOT_OFFSET_Y = 7
            const val UPDATE_DOT_SIZE = 7
            const val SEARCH_HIST_ROW_HEIGHT = 32
            const val SEARCH_HIST_LABEL_WIDTH = 46
            const val PLAYER_TOP_INFO_HEIGHT = 72
            const val PLAYER_NOTICE_MAX_WIDTH = 520
            const val PLAYER_HUD_PAD_TOP = 70
            const val PLAYER_TRANSPORT_HEIGHT = 47
            const val PLAYER_TRANSPORT_ICON = 43
            const val PLAYER_SEEK_MARGIN_LEFT = 13
            const val PLAYER_SEEK_MARGIN_RIGHT = 26
            const val PLAYER_OPTIONS_PAD_TOP = 20
            const val PLAYER_OPTION_GAP = 34
            const val PLAYER_STATUS_GAP = 30
            const val PLAYER_ARROW_WIDTH = 75
            const val PLAYER_ARROW_HEIGHT = 38
            const val MENU_LABEL_WIDTH = 110
            const val GRID_ROW_MIN_HEIGHT = 120
            const val TOUCH_SCRUB_TOP_OFFSET = 150
            const val TOUCH_BOOST_TOP_OFFSET = 120
            const val TOUCH_HINT_SIDE_OFFSET = 360
            const val TOUCH_SWIPE_MIN_DP = 56
            const val TOUCH_FLING_MIN_DP = 28
            const val TOUCH_HINT_PAD_H = 26
            const val TOUCH_SEEK_PAD_H = 22
            const val HOME_MIN_CONTENT_WIDTH = 320
            const val HOME_MIN_CARD_WIDTH = 90
            const val DIALOG_MIN_CONTENT_HEIGHT = 48
            const val DIALOG_MIN_SCROLL_BUDGET = 64
            const val DIALOG_MIN_PANEL_HEIGHT = 160
            const val COUNTRY_POPUP_MIN_WIDTH = 200
            const val COUNTRY_POPUP_MAX_WIDTH = 300
            const val LOGIN_SPINNER_STROKE_DP = 2.2
            const val LOGIN_CHECK_HALF_DP = 4.2f
            const val LOGIN_HORIZONTAL_MARGIN = 64
            const val BUTTON_DENSE_MIN_WIDTH = 52
            const val BUTTON_CHIP_MIN_WIDTH = 56
            const val BUTTON_DIALOG_MIN_WIDTH = 64
            const val PAGING_LABEL_WIDTH = 95
            const val SLIDER_TRACK_THICKNESS_DP = 4
            const val SLIDER_KNOB_RADIUS_DP = 5
            const val TOOLS_QR_INNER_SIDE = 156
            const val TOOLS_STEP_BADGE_SIZE = 20
            const val TOOLS_URL_PAD_V = 5

            /** 登录输入框与按钮尺寸。 */
            const val LOGIN_FIELD_HEIGHT = 56
            const val LOGIN_INPUT_PAD = 30
            const val LOGIN_REGION_WIDTH = 116
            const val LOGIN_SEND_WIDTH = 158
            const val LOGIN_BUTTON_HEIGHT = 60

            /** 弹窗顶部与左右内边距（底部复用 [GAP_GROUP]）。 */
            const val DIALOG_PAD_TOP = 26
            const val DIALOG_PAD_SIDE = 22

            /** 焦点描边与柔光带参数。 */
            const val RING = 2
            const val SOFT_BAND = 6
            const val SOFT_BAND_LARGE = 10
            const val FOCUS_SCALE = 1.05f
            const val DURATION_MS = 200L
            const val FOCUS_BLEED = 7

            /** 按钮高度档位与英雄按钮内边距（其余内边距复用通用间距阶梯）。 */
            const val BUTTON_COMPACT = 40
            const val BUTTON_DIALOG = 36
            const val BUTTON_NORMAL = 48
            const val BUTTON_HERO = 56
            const val BUTTON_PAD_HERO = 36
            const val BUTTON_MIN_WIDTH_TIGHT = 44
            const val BUTTON_MIN_WIDTH = 92

            /** 顶部工具栏高度。 */
            const val TOOLBAR_HEIGHT = 88

            /** 电视选集网格参数（页边距复用 [PAGE_SIDE_PAD]）。 */
            const val EPISODE_COLUMNS = 10
            const val EPISODE_CELL_GAP = 6
            const val EPISODE_CELL_MIN = 32
        }
    }

    /**
     * 调试日志、性能采样和播放诊断上报上限。
     */
    object Diagnostics {
        /** 进程内播放诊断记录上限。 */
        const val PLAYBACK_MAX_REPORTS = 12

        /** 解码器错误上报上限。 */
        const val PLAYBACK_MAX_CODEC_ERROR_REPORTS = 3

        /** 播放失败后延迟上报的时间。 */
        const val PLAYBACK_REPORT_DELAY_MS = 1_500L

        /** 调试问题列表上限。 */
        const val MAX_ISSUES = 30

        /** 调试日志滚动条数上限。 */
        const val DEBUG_LOG_LIMIT = 40

        /** 性能采样间隔。 */
        const val PERF_INTERVAL_MS = 2_000L

        /** GPU 名称读取重试次数。 */
        const val PERF_GPU_RETRIES = 3

        /** 每多少次采样记录一条慢样本。 */
        const val PERF_SLOW_EVERY = 3

        /** 封面耗时诊断样本上限。 */
        const val ARTWORK_TIMING_SAMPLE_LIMIT = 8_000
    }
}
