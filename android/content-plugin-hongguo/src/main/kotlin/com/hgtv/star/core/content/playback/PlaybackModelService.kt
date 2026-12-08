// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

    /**
     * 取一集的播放模型（`video_model`）。
     *
     * 平台要求请求里的 `device_id`、`iid`、签名密文和注册 Cookie 来自同一台设备。
     * 候选表只保留「新路由 + 老路径」两条并串行探测；第一条业务失败才试第二条。
     * `HTTP 200 + 空响应` 由 [ContentRepository.text] 统一重试一次，仍为空即失败。
     */
    internal fun ContentRepository.videoModelImpl(
        id: String,
        playback: PlaybackProfile,
        queue: List<String> = emptyList(),
        direct: Boolean = false,
    ): JSONObject {
        // TNC 下发候选域名；最近成功的排第一。每条实际请求独立 20 秒，候选之间不共享超时。
        val hosts=TncConfigStore.orderedApiHosts().take(AppConfig.Content.MODEL_HOST_ATTEMPTS)
        // 官方前台单集走 `video_model`；批量补货先走 `multi_video_model/preload`。
        val candidates=listOf(ContentRepository.PLAYER_MODEL_PATH)
        // 播放接口对**匿名设备**也放行（官方 App 冷启动未登录即可播放，见 HAR），
        // 前提是这台设备已在服务端注册过（见 [registerDevice]）：未注册回 `101000 服务异常`
        // 或 `200 + 0 字节`，注册后回 `code 0` + 完整播放模型。
        // 播放与其它业务请求共用当前主身份；登录后 Cookie 也切到账号设备。
        val cookie=primaryCookieHeader().takeIf { it.isNotEmpty() }
        // 记住的那条路径排到最前（见 [preferredModelPath]）。
        val ordered=if(preferredModelPath.isEmpty()) candidates
            else candidates.sortedByDescending { it==preferredModelPath }
        val scope=RequestScope.current()
        // 同一集刚取过就复用：推荐页预热、正片起播、下一集预取会**同时**要同一集的地址，
        // 各发一轮就是三份并发（见下面的单飞闸门）。缓存只在真实播放错误时作废。
        // 键里带播放档案、[deviceLevel] 与 [modelCacheGen]：不同类型 / 平台不能复用模型。
        val requestLevel=if(direct) ContentRepository.DIRECT_DEVICE_LEVEL else deviceLevel
        cachedModel(id,playback,requestLevel)?.let { return it }
        // **进程级单飞**：这条接口对并发极敏感（20 并发 0 命中、单发 50~80% 命中），
        // 而点一次播放就可能同时存在主实例 / 预取实例 / 推荐页预热实例三份请求。
        // 因此整个取地址段串行化：后来的等前一个结束，然后再查一次上面那份缓存。
        ContentRepository.foregroundModelWaiters.incrementAndGet()
        // 前台开始取当前集时，后台 preload 立即让路：取消它在途请求并释放闸门，
        // 不让用户点下一集时排在后台补货后面。
        ContentRepository.backgroundModelScope?.cancel()
        try {
            val gate=ContentRepository.modelGate
            // 排队与网络请求分开计时：等闸门最多 20 秒，拿到闸门后每条链接仍有完整 20 秒。
            val waitMs=ADDRESS_ATTEMPT_TIMEOUT_MS
            if(!gate.tryAcquire(waitMs,TimeUnit.MILLISECONDS)) {
                throw addressTimeout()
            }
            try {
                cachedModel(id,playback,requestLevel)?.let { return it }
                if(direct) {
                    val host=hosts.firstOrNull { it.isNotBlank() } ?: "api5-normal-sinfonlinea.fqnovel.com"
                    try {
                        val model=probeModelPath(
                            "https://$host",
                            ContentRepository.PLAYER_MODEL_PATH,
                            id,
                            cookie,
                            playback,
                            bodyOverride=ContentPlaybackParser.directModelBody(id,playback),
                            requestLevel=ContentRepository.DIRECT_DEVICE_LEVEL,
                            stage="model-direct",
                        )
                        rememberModel(id,playback,model,level=ContentRepository.DIRECT_DEVICE_LEVEL)
                        TncConfigStore.markHostSuccess(host)
                        NetLog.emit("model direct host=$host accepted level=${ContentRepository.DIRECT_DEVICE_LEVEL}")
                        return model
                    } catch(e: V5SignatureFailedException) {
                        throw e
                    } catch(e: IOException) {
                        // 直连是前台加速路径；失败时仍回落到既有批量 / 兼容路径，不牺牲可播性。
                        NetLog.emit("model direct host=$host fallback ${e.javaClass.simpleName}")
                    }
                }
                // 播放器打开取当前集 + 后 14 集：官方同一批可返回 15 个模型，
                // 覆盖短剧常见的快速跳到第 8 / 15 集，避免第二次请求撞设备额度。
                // 更远的集交给首帧稳定后的后台批量补货。
                val batchIds=(listOf(id)+queue)
                    .filter { it.matches(Regex("[0-9]{1,30}")) }
                    .distinct()
                    .take(ContentRepository.PLAYER_MODEL_BATCH_LIMIT)
                var batchModel: JSONObject?=null
                for((hostIndex,host) in hosts.withIndex()) {
                    if(hostIndex>0) {
                        NetLog.retry("model_batch",hostIndex+1,hosts.size,"previous host returned no model")
                    }
                    try {
                        val models=tryBatchModel(
                            "https://$host",
                            ContentRepository.BATCH_MODEL_PATH,
                            "player",
                            batchIds,
                            cookie,
                            playback,
                        )
                        rememberModels(models,playback,deviceLevel)
                        batchModel=models[id]
                        if(batchModel!=null) {
                            TncConfigStore.markHostSuccess(host)
                            NetLog.emit("model batch host=$host accepted")
                            break
                        }
                    } catch(e: V5SignatureFailedException) {
                        // 批量接口对部分剧集会直接回 200 + 0B。它不是播放器错误，
                        // 也不能阻断单集兼容路径：立即停掉批量重试，转下面的一次单集请求。
                        NetLog.emit("model batch host=$host empty; fallback single")
                        break
                    } catch(e: AddressTimeoutException) {
                        NetLog.emit("model batch host=$host timeout")
                    } catch(e: IOException) {
                        NetLog.emit("model batch host=$host failed ${e.javaClass.simpleName}")
                    }
                }
                if(batchModel!=null) return batchModel
                val model=fetchModel(id,scope,ordered,hosts,cookie,playback)
                rememberModel(id,playback,model,level=deviceLevel)
                return model
            } finally {
                gate.release()
            }
        } finally {
            ContentRepository.foregroundModelWaiters.decrementAndGet()
        }
    }

    /** 播放模型的合并缓存键：集 + 播放档案 + 当前档位 + 身份代次（见 [videoModelImpl]）。 */
    private fun ContentRepository.modelCacheKey(id: String,playback: PlaybackProfile,level: Int)=
        "$id@${playback.contentType}:${playback.videoPlatform}@$level@g${ContentRepository.modelCacheGen}"

    private fun ContentRepository.cachedModel(id: String,playback: PlaybackProfile,level: Int): JSONObject? {
        val key=modelCacheKey(id,playback,level)
        val entry=modelCache[key] ?: return null
        val now=System.currentTimeMillis()
        if(now-entry.createdAt>AppConfig.Playback.MODEL_CACHE_TTL_MS) {
            modelCache.remove(key,entry)
            return null
        }
        entry.lastAccessAt=now
        return entry.model
    }

    private fun ContentRepository.rememberModel(
        id: String,
        playback: PlaybackProfile,
        model: JSONObject,
        level: Int,
        at: Long = System.currentTimeMillis(),
    ) {
        val key=modelCacheKey(id,playback,level)
        if(modelCache.size>=ContentRepository.MODEL_CACHE_LIMIT && !modelCache.containsKey(key)) {
            modelCache.minByOrNull { it.value.lastAccessAt }?.key?.let(modelCache::remove)
        }
        modelCache[key]=ModelCacheEntry(
            model=model,
            createdAt=at,
            lastAccessAt=at,
        )
    }

    private fun ContentRepository.rememberModels(
        models: Map<String,JSONObject>,
        playback: PlaybackProfile,
        level: Int,
    ) {
        if(models.isEmpty()) return
        val at=System.currentTimeMillis()
        models.forEach { (videoId,model) -> rememberModel(videoId,playback,model,level,at) }
    }

    /**
     * [videoModelImpl] 里真正打请求的那一段（持锁执行，见那里的 `modelGate`）。
     *
     * 平台只接受注册下发的 `device_id`。`HTTP 200 + 空响应` 由 [ContentRepository.text]
     * 统一重试一次，仍为空直接失败。
     */
    private fun ContentRepository.fetchModel(
        id: String,
        scope: RequestScope?,
        ordered: List<String>,
        hosts: List<String>,
        cookie: String?,
        playback: PlaybackProfile,
    ): JSONObject {
        var failure: IOException?=null
        for((hostIndex,host) in hosts.withIndex()) {
            if(hostIndex>0) {
                NetLog.retry("model_host",hostIndex+1,hosts.size,failure?.message.orEmpty())
            }
            for((pathIndex,path) in ordered.withIndex()) {
                if(pathIndex>0) {
                    NetLog.retry("model_path",pathIndex+1,ordered.size,"previous path returned no model")
                }
                val model=try {
                    RequestScope.withScope(scope) {
                        tryModelPath("https://$host",path,id,cookie,playback)
                    }
                } catch(e: IOException) {
                    // 用户切走了（取消域）：这不是「这条路不通」，不该再往下试。
                    if(isInterruption(e) || e.message=="请求已取消") throw e
                    if(e is V5SignatureFailedException) throw e
                    failure=e
                    null
                }
                if(model!=null) {
                    preferredModelPath=path
                    TncConfigStore.markHostSuccess(host)
                    NetLog.emit("model host=$host path=$path accepted")
                    return model
                }
            }
        }
        // 全失败：把记住的那条也作废，下一次从候选表第一条重新开始——
        // 否则记着的那条死路会一直排在队首，每次起播先白花一次往返。
        preferredModelPath=""
        throw failure ?: IOException("播放接口暂不可用")
    }

    /**
     * 在一条路径上请求一次播放模型。
     *
     * 空响应由 [ContentRepository.text] 统一重试一次，仍为空直接失败。
     */
    private fun ContentRepository.tryModelPath(
        host: String,
        path: String,
        id: String,
        cookie: String?,
        playback: PlaybackProfile,
    ): JSONObject {
        return probeModelPath(host,path,id,cookie,playback)
    }

    /** 播放请求使用当前唯一的主身份；登录后以账号设备为准。 */
    internal fun ContentRepository.modelProfile(): Map<String,String> {
        val identity=primaryIdentity()
        val customOnly=customDeviceId.isNotBlank()
        val registeredId=if(identity.account) {
            identity.profile["device_id"].orEmpty()
        } else {
            deviceIdentity["device_id"].orEmpty()
        }
        val registeredIid=if(identity.account) {
            identity.profile["iid"].orEmpty()
                .ifBlank { identity.profile["install_id"].orEmpty() }
        } else {
            deviceIdentity["iid"].orEmpty()
        }
        // 未登录时必须由本机身份提供 device_id，不能拿内置旧 ID 冒充。
        // 自定义模式只有 device_id；正常注册态和登录态仍要求 IID。
        if(registeredId.isBlank() || (!customOnly && registeredIid.isBlank())) {
            throw DeviceNotRegisteredException()
        }
        val base=LinkedHashMap(VendorConstants.device).apply {
            putAll(identity.profile)
            put("device_id",registeredId)
            if(customOnly) {
                remove("iid")
                remove("install_id")
                remove("device_token")
                remove("klink_egdi")
            } else {
                put("iid",registeredIid)
            }
            putAll(PROTOCOL_VALUES)
            for(key in listOf("version_code","manifest_version_code","update_version_code","pv_player")) this[key]="74332"
            this["version_name"]="7.4.3.32"
        }
        return modelQueryProfile(base)
    }

    /** 官方 `video_model` query 的字段集合与顺序；设备档案里的其它字段不带进播放请求。 */
    internal fun ContentRepository.modelQueryProfile(values: Map<String,String>): LinkedHashMap<String,String> =
        linkedMapOf<String,String>().apply {
            for(key in ContentRepository.MODEL_QUERY_KEYS) {
                if(key=="_rticket") {
                    put(key,values[key].orEmpty())
                } else {
                    values[key]?.takeIf { it.isNotBlank() }?.let { put(key,it) }
                }
            }
        }

    /**
     * 作废当前设备签发的播放模型缓存。
     *
     * 重试时设备号本身不能伪造，只能等界面层重新注册；这里只保证下一次取流
     * 不会命中旧身份留下的模型。
     */
    internal fun ContentRepository.invalidateModelCache() {
        synchronized(ContentRepository.deviceRotateLock) { ContentRepository.modelCacheGen++ }
    }

    /**
     * 在 [path] 上打**一次**播放模型请求。
     *
     * `HTTP 200 + 空响应` 由 [ContentRepository.text] 统一重试一次，仍为空直接失败。
     */
    private fun ContentRepository.probeModelPath(
        host: String,
        path: String,
        id: String,
        cookie: String?,
        playback: PlaybackProfile,
        bodyOverride: String? = null,
        requestLevel: Int = deviceLevel,
        stage: String = "model",
    ): JSONObject {
        val body=bodyOverride ?: ContentPlaybackParser.modelBody(id,path,playback,requestLevel)
        val payload=java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.GZIPOutputStream(out).use { it.write(body.toByteArray()) }
        }.toByteArray()
        waitModelSlot()
        // 注册档案包含大量仅供 device_register 使用的字段。播放接口只接受
        // MODEL_QUERY_KEYS 这一组；整份档案直接交给 signer 会把 openudid、
        // profile-format、device_token 等全部拼进 query，服务端随即回 200 + 0 字节。
        val profile=modelProfile()
        // 档案要同时交给 query 与密文（`x-medusa` 里编了 device_id），否则服务端回 110001。
        val signed=signer.sign(host+path,profile,payload,deviceOverride=profile)
        val extra=linkedMapOf<String,String>()
        if(cookie!=null) extra["Cookie"]=cookie
        extra["Content-Encoding"]="gzip"
        // 视频接口按官方 7.4.3.32 抓包单独覆盖：
        // * passport-sdk-version=5051452（不是内容接口的 6031190）
        // * lc=101 / x-ss-dp=8662
        // * 官方没有空 x-tt-dt，也没有 x-tt-request-tag
        val videoHeaders=LinkedHashMap(signed.headers).apply {
            remove("x-tt-dt")
            remove("x-tt-request-tag")
            put("passport-sdk-version","5051452")
            put("lc","101")
            put("x-ss-dp","8662")
            put("x-vc-bdturing-sdk-version","4.0.3.cn")
            put("x-tt-trace-id",VendorConstants.traceId())
            putAll(extra)
        }
        val request=signed.copy(headers=videoHeaders)
        var stable=false
        val response=text(
            signed.url,
            request,
            client=addressClient(ADDRESS_ATTEMPT_TIMEOUT_MS),
            storeRegionHeaders=false,
        ) { r -> stable=r.header("tt_stable")=="1" }
        val data=JSONObject(response)
        val code=data.optInt("Code",data.optInt("code",0))
        NetLog.emit("$stage path=$path type=${playback.contentType}/${playback.videoPlatform} level=$requestLevel id=${profile["device_id"]?.takeLast(6)} bytes=${response.length} code=$code")
        // 业务码非 0 就是这一条路不通（110001 是旧路径的「未知异常」，100001 是参数错误）。
        if(code!=0) {
            throw IOException("播放接口暂不可用（${code}）")
        }
        val model=ContentPlaybackParser.videoModelOf(data)
            ?: throw IOException("播放接口暂不可用（没有播放模型）")
        return model
    }

    /**
     * 打一次官方批量播放模型请求，并解析 `data.<video_id>.video_model`。
     *
     * 非空但业务失败时由调用方走单集兼容兜底。
     */
    private fun ContentRepository.tryBatchModel(
        host: String,
        path: String,
        scene: String,
        ids: List<String>,
        cookie: String?,
        playback: PlaybackProfile,
    ): Map<String,JSONObject> {
        if(ids.isEmpty()) return emptyMap()
        val body=ContentPlaybackParser.batchModelBody(ids,playback,scene,deviceLevel)
        val payload=java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.GZIPOutputStream(out).use { it.write(body.toByteArray()) }
        }.toByteArray()
        waitModelSlot()
        val profile=modelProfile()
        val signed=signer.sign(host+path,profile,payload,deviceOverride=profile)
        val extra=linkedMapOf<String,String>()
        if(cookie!=null) extra["Cookie"]=cookie
        extra["Content-Encoding"]="gzip"
        val videoHeaders=LinkedHashMap(signed.headers).apply {
            remove("x-tt-dt")
            remove("x-tt-request-tag")
            put("passport-sdk-version","5051452")
            put("lc","101")
            put("x-ss-dp","8662")
            put("x-vc-bdturing-sdk-version","4.0.3.cn")
            put("x-tt-trace-id",VendorConstants.traceId())
            putAll(extra)
        }
        val request=signed.copy(headers=videoHeaders)
        var stable=false
        val response=text(
            signed.url,
            request,
            client=addressClient(ADDRESS_ATTEMPT_TIMEOUT_MS),
            storeRegionHeaders=false,
        ) { r -> stable=r.header("tt_stable")=="1" }
        val data=JSONObject(response)
        val code=data.optInt("Code",data.optInt("code",0))
        val models=ContentPlaybackParser.parseBatchModels(data,ids)
        NetLog.emit("model batch path=$path scene=$scene type=${playback.contentType}/${playback.videoPlatform} level=$deviceLevel id=${profile["device_id"]?.takeLast(6)} bytes=${response.length} code=$code models=${models.size}/${ids.size}")
        if(code!=0) {
            throw IOException("播放接口暂不可用（${code}）")
        }
        return models
    }

    /**
     * 两次播放模型请求之间至少隔 [MODEL_SPACING_MS]，**进程级**节流。
     *
     * 必须先持有 `modelGate`（见 [videoModelImpl]）：只有全局串行时这个时间戳才说得清
     * 「上一次是什么时候打的」。第一次不等待（时间戳初值 0）。
     *
     * 这里只挡异常连打，不承担设备额度控制；身份失效由重注册处理。
     */
    private fun ContentRepository.waitModelSlot() {
        if(modelSpacing<=0L) return
        val wait=ContentRepository.modelLastAttemptAt.get()+modelSpacing-System.currentTimeMillis()
        if(wait>0L) {
            try {
                Thread.sleep(wait)
            } catch(e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("请求已取消")
            }
        }
        ContentRepository.modelLastAttemptAt.set(System.currentTimeMillis())
    }

    /**
     * 用一次官方批量接口预取一组播放模型。
     *
     * 推荐页与正式播放页的批量窗口由界面层决定；这里只负责把整组 ID 放进同一次请求，
     * 并把响应写进共享模型缓存，后续 [stream] 直接命中。
     */
    internal fun ContentRepository.prefetchModelsImpl(
        ids: List<String>,
        playback: PlaybackProfile,
    ): Int {
        val batchIds=ids
            .filter { it.matches(Regex("[0-9]{1,30}")) }
            .distinct()
            // 后台补货只补当前缓存缺口，避免把 player 已经拿到的当前集 / 后 2 集再请求一遍。
            .filter { cachedModel(it,playback,deviceLevel)==null }
            .take(ContentRepository.PRELOAD_MODEL_LIMIT)
        if(batchIds.isEmpty()) return 0
        val gate=ContentRepository.modelGate
        val waitMs=ADDRESS_ATTEMPT_TIMEOUT_MS
        if(!gate.tryAcquire(waitMs,TimeUnit.MILLISECONDS)) {
            throw addressTimeout()
        }
        val scope=RequestScope()
        try {
            // 前台已经在等模型时，后台这次直接跳过；下次首帧稳定后的调度会再补。
            ContentRepository.backgroundModelScope=scope
            if(ContentRepository.foregroundModelWaiters.get()>0) return 0
            val cookie=primaryCookieHeader().takeIf { it.isNotEmpty() }
            val host=TncConfigStore.preferredHost()
            val models=RequestScope.withScope(scope) {
                try {
                    tryBatchModel(
                        "https://$host",
                        ContentRepository.BATCH_MODEL_PATH,
                        "player",
                        batchIds,
                        cookie,
                        playback,
                    )
                } catch(failure: Exception) {
                    // 后台补货是纯加速项，空包 / 网络错误不能冒泡成未捕获协程异常。
                    NetLog.emit("model prefetch host=$host skipped ${failure.javaClass.simpleName}")
                    emptyMap()
                }
            }
            if(models.isNotEmpty()) TncConfigStore.markHostSuccess(host)
            rememberModels(models,playback,deviceLevel)
            return models.size
        } finally {
            if(ContentRepository.backgroundModelScope===scope) ContentRepository.backgroundModelScope=null
            gate.release()
        }
    }

    internal fun ContentRepository.addressClient(budgetMs: Long): OkHttpClient {
        val bucket=(
            (budgetMs.coerceIn(1L,ADDRESS_ATTEMPT_TIMEOUT_MS) +
                AppConfig.Content.MODEL_BUDGET_BUCKET_MS - 1) /
                AppConfig.Content.MODEL_BUDGET_BUCKET_MS
            ) * AppConfig.Content.MODEL_BUDGET_BUCKET_MS
        synchronized(addressClients) {
            addressClients[bucket]?.let { return it }
            val client=http.newBuilder()
                .connectTimeout(bucket,TimeUnit.MILLISECONDS)
                .readTimeout(bucket,TimeUnit.MILLISECONDS)
                .writeTimeout(bucket,TimeUnit.MILLISECONDS)
                .callTimeout(bucket,TimeUnit.MILLISECONDS)
                .build()
            if(addressClients.size>=AppConfig.Content.ADDRESS_CLIENT_CACHE_LIMIT) {
                addressClients.keys.firstOrNull()?.let(addressClients::remove)
            }
            addressClients[bucket]=client
            return client
        }
    }
    /**
     * 等待闸门或单条播放地址链接超时时抛出的异常。
     *
     * 用独立的 [AddressTimeoutException]：它不能伪装成 [java.io.InterruptedIOException]，
     * 否则会被界面侧当成「用户切页造成的取消」静默丢掉。超时与取消必须分开：
     * 前者要清地址 / DNS / 连接池后自动重来，后者什么都不该做。
     */
    internal fun ContentRepository.addressTimeout(cause: Throwable? = null): AddressTimeoutException =
        AddressTimeoutException("播放地址请求超过 ${ADDRESS_ATTEMPT_TIMEOUT_MS}ms",cause)

    /** OkHttp 的 callTimeout / readTimeout 或本仓库的预算耗尽都算地址超时。 */
    internal fun Throwable.isAddressTimeout(): Boolean {
        var current: Throwable?=this
        var depth=0
        while(current!=null && depth<8) {
            if(current is AddressTimeoutException || current is java.net.SocketTimeoutException) return true
            if(current is java.io.InterruptedIOException &&
                current.message.orEmpty().contains("timeout",ignoreCase=true)) return true
            current=current.cause
            depth++
        }
        return false
    }
