// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.huangguo;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.json.JSONObject;

/**
 * huangguo 官方源 API 客户端。
 *
 * 每条线路 (scope, origin) 一条加密会话；请求失败按线路顺序轮换，
 * 固定线路优先。未登录调用都是公开接口；本实现只覆盖浏览 / 搜索 / 播放，
 * 登录、点赞等写操作不在此范围。
 */
final class HgApiRuntime {
    private static final int TIMEOUT_MS = 10_000;
    private static final String[] SCOPES = {"public", "dynamic", "playback", "user"};

    private final ConcurrentHashMap<String, SessionPair> sessions = new ConcurrentHashMap<>();
    private final ReentrantLock handshakeLock = new ReentrantLock();
    private volatile String origin = "";

    private static final class SessionPair {
        volatile HgEdgeCrypto.Session session;
        final ReentrantLock lock = new ReentrantLock();
        SessionPair(HgEdgeCrypto.Session session) { this.session = session; }
    }

    /** 当前线路 origin。 */
    String origin() { return origin; }

    /** 切换线路。 */
    void setOrigin(String value) {
        if (value != null && value.startsWith("https://")) {
            String normalized = value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
            if (!normalized.equals(this.origin)) {
                this.origin = normalized;
            }
        }
    }

    /**
     * 发一次官方源调用。加密通道按 (scope, origin) 缓存；
     * 先走当前及固定线路，全部失败后再兜底尝试发布页发现的镜像线路。
     */
    JSONObject call(String method, String path, JSONObject body) throws Exception {
        List<String> candidates = HgLines.candidates(origin);
        Set<String> tried = new HashSet<>();
        Exception lastError = null;
        for (int attempt = 0; attempt < Math.min(candidates.size(), 6); attempt++) {
            String candidate = candidates.get(attempt);
            tried.add(candidate);
            try {
                setOrigin(candidate);
                return callSingle(candidate, method, path, body);
            } catch (Exception error) {
                if (error instanceof HgApiException) throw error;
                lastError = error;
                clearOriginSessions(candidate);
            }
        }
        List<String> mirrors = HgLines.discoverMirrors();
        int mirrorBudget = 4;
        for (String mirror : mirrors) {
            if (!tried.add(mirror)) continue;
            if (mirrorBudget-- <= 0) break;
            try {
                setOrigin(mirror);
                return callSingle(mirror, method, path, body);
            } catch (Exception error) {
                if (error instanceof HgApiException) throw error;
                lastError = error;
                clearOriginSessions(mirror);
            }
        }
        throw lastError != null ? lastError : new IllegalStateException("所有线路不可用");
    }

    private void clearOriginSessions(String originUrl) {
        for (String scope : SCOPES) {
            sessions.remove(scope + "|" + originUrl);
        }
    }

    /** 单线路调用。 */
    private JSONObject callSingle(String origin, String method, String path, JSONObject body) throws Exception {
        String scope = scopeFor(method, path);
        String sessionKey = scope + "|" + origin;
        SessionPair pair = ensureSession(sessionKey, origin, scope);
        pair.lock.lock();
        try {
            if (pair.session.isStale()) {
                pair.session = handshake(origin, scope);
            }
            HgEdgeCrypto.Session session = pair.session;
            int sequence = ++session.sequence;
            String encoded = body == null ? "" : HgEdgeCrypto.encodeBase64(
                    body.toString().getBytes(StandardCharsets.UTF_8));
            JSONObject envelope = new JSONObject();
            envelope.put("method", method);
            envelope.put("path", path);
            envelope.put("body", encoded);
            envelope.put("content_type", body == null ? "" : "application/json");
            String payload = HgEdgeCrypto.encryptRequest(session, envelope, null, sequence);
            String url = origin + "/api/" + scope + "/request";
            HgHttp.HttpResult response = HgHttp.post(url, payload, TIMEOUT_MS);
            if (response.status >= 400) {
                sessions.remove(sessionKey, pair);
                throw new IllegalStateException("HTTP " + response.status);
            }
            JSONObject result = new JSONObject(response.body);
            if (!"result".equals(result.optString("type"))) {
                throw new IllegalStateException("响应类型无效");
            }
            long respTs = result.optLong("ts", -1L);
            long expectedTs = System.currentTimeMillis() / 1000L + session.clockOffsetSec;
            if (!session.sid.equals(result.optString("sid"))
                    || !session.kid.equals(result.optString("kid"))
                    || sequence != result.optInt("seq", -1)
                    || respTs <= 0L
                    || Math.abs(respTs - expectedTs) > 30L) {
                throw new IllegalStateException("加密响应不匹配");
            }
            String ciphertext = result.optString("ciphertext", "");
            if (ciphertext.isEmpty()) throw new IllegalStateException("响应缺少 ciphertext");
            byte[] plain = HgEdgeCrypto.decryptResponse(session, sequence, respTs, ciphertext);
            JSONObject inner = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            int innerStatus = inner.optInt("status", 0);
            String encodedBody = inner.optString("body", "");
            String decodedBody = encodedBody.isEmpty() ? "" : new String(
                    HgEdgeCrypto.decodeBase64(encodedBody), StandardCharsets.UTF_8);
            if (innerStatus < 200 || innerStatus >= 300) {
                String msg = inner.optString("msg", "");
                if (msg.isEmpty() && !decodedBody.isEmpty() && decodedBody.trim().startsWith("{")) {
                    try {
                        JSONObject errJson = new JSONObject(decodedBody);
                        msg = errJson.optString("msg", errJson.optString("error", ""));
                    } catch (Exception ignored) {
                    }
                }
                throw new HgApiException(innerStatus, msg.isEmpty() ? "HTTP " + innerStatus : msg);
            }
            if (decodedBody.isEmpty()) return new JSONObject();
            return new JSONObject(decodedBody);
        } finally {
            pair.lock.unlock();
        }
    }

    /** 握手或复用会话。 */
    private SessionPair ensureSession(String key, String origin, String scope) throws Exception {
        SessionPair existing = sessions.get(key);
        if (existing != null) return existing;
        handshakeLock.lock();
        try {
            existing = sessions.get(key);
            if (existing != null) return existing;
            HgEdgeCrypto.Session fresh = handshake(origin, scope);
            SessionPair pair = new SessionPair(fresh);
            sessions.put(key, pair);
            return pair;
        } finally {
            handshakeLock.unlock();
        }
    }

    /** 与服务端握手，建立一条加密通道。 */
    private HgEdgeCrypto.Session handshake(String origin, String scope) throws Exception {
        java.security.KeyPair keyPair = HgEdgeCrypto.generateKeyPair();
        byte[] publicKey = HgEdgeCrypto.exportRawPublicKey(keyPair.getPublic());
        String clientPub = HgEdgeCrypto.encodeBase64Url(publicKey);
        String hello = new JSONObject()
                .put("v", 1)
                .put("type", "hello")
                .put("client_pub", clientPub)
                .toString();
        String url = origin + "/api/" + scope + "/request";
        HgHttp.HttpResult response = HgHttp.post(url, hello, TIMEOUT_MS);
        if (response.status != 200) throw new IllegalStateException("握手 HTTP " + response.status);
        JSONObject helloResponse = new JSONObject(response.body);
        if (helloResponse.optInt("v", 0) != 1 || !"hello".equals(helloResponse.optString("type"))) {
            throw new IllegalStateException("握手响应类型无效");
        }
        byte[] serverPub = HgEdgeCrypto.decodeBase64Url(helloResponse.getString("server_pub"));
        byte[] shared = HgEdgeCrypto.sharedSecret(keyPair.getPrivate(), serverPub);
        return new HgEdgeCrypto.Session(scope, helloResponse, shared);
    }

    /** 按 method + path 选择加密通道 scope（对齐官网 __cloudfrontCompat.encryptedAPIRoutes）。 */
    static String scopeFor(String method, String path) {
        int queryIdx = path.indexOf('?');
        String pathname = queryIdx >= 0 ? path.substring(0, queryIdx) : path;
        String query = queryIdx >= 0 ? path.substring(queryIdx + 1) : "";
        String[] segments = pathname.split("/");
        // playback
        if ("POST".equals(method) && (pathname.endsWith("/playback") || pathname.endsWith("/playback/previews"))) {
            return "playback";
        }
        if ("GET".equals(method) && "/api/videos".length() < pathname.length()
                && pathname.startsWith("/api/videos/") && pathname.endsWith("/play")) {
            return "playback";
        }
        // user
        if (pathname.startsWith("/api/account/")) {
            return "user";
        }
        // dynamic
        if ("/api/home".equals(pathname)
                || "/api/search".equals(pathname)
                || "/api/whoami".equals(pathname)
                || "/api/edge/image".equals(pathname)
                || pathname.startsWith("/api/videos/recommend")) {
            return "dynamic";
        }
        if ("GET".equals(method) && segments.length >= 4 && "videos".equals(segments[2]) && isNumeric(segments[3])) {
            if (segments.length == 4 || "comments".equals(segments[4]) || "next".equals(segments[4])) {
                return "dynamic";
            }
        }
        if ("GET".equals(method) && segments.length >= 4 && "posts".equals(segments[2]) && isNumeric(segments[3])) {
            if (segments.length == 4 || "comments".equals(segments[4])) {
                return "dynamic";
            }
        }
        if (query.contains("sort=random") || query.contains("sort=rand")) {
            return "dynamic";
        }
        return "public";
    }

    private static boolean isNumeric(String value) {
        if (value == null || value.isEmpty()) return false;
        for (int index = 0; index < value.length(); index++) {
            char c = value.charAt(index);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    /** 上游业务错误（非传输层）。 */
    static final class HgApiException extends IllegalStateException {
        final int status;
        HgApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }
}
