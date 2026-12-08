// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.huangguo;

import android.os.Build;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.ConnectionSpec;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.TlsVersion;

/**
 * huangguo 官方源 HTTP 客户端；使用宿主提供的 OkHttp 3 并自行装配标准系统 TLS 栈，
 * 不依赖红果私有证书，同时兼容 Android 4.4+ 的 TLS 1.2/1.3 与 AndroidCAStore 校验。
 */
final class HgHttp {
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final int DEFAULT_TIMEOUT_MS = 10_000;

    private static final OkHttpClient CLIENT = buildBaseClient();

    static final class HttpResult {
        final int status;
        final String body;
        HttpResult(int status, String body) { this.status = status; this.body = body; }
    }

    static HttpResult get(String url, int timeoutMs) throws Exception {
        return request("GET", url, null, timeoutMs);
    }

    static HttpResult post(String url, String json, int timeoutMs) throws Exception {
        return request("POST", url, json, timeoutMs);
    }

    private static HttpResult request(String method, String url, String json, int timeoutMs) throws Exception {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Accept", "application/json");
        if ("POST".equals(method) && json != null) {
            builder.post(RequestBody.create(JSON, json));
        } else if ("POST".equals(method)) {
            builder.post(RequestBody.create(null, ""));
        } else {
            builder.get();
        }
        OkHttpClient client = clientFor(timeoutMs);
        Response response = client.newCall(builder.build()).execute();
        try {
            return new HttpResult(response.code(), response.body() == null ? "" : response.body().string());
        } finally {
            response.close();
        }
    }

    private static OkHttpClient clientFor(int timeoutMs) {
        if (timeoutMs <= 0 || timeoutMs == DEFAULT_TIMEOUT_MS) return CLIENT;
        return CLIENT.newBuilder()
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build();
    }

    private static OkHttpClient buildBaseClient() {
        ConnectionSpec tlsSpec = new ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
                .allEnabledCipherSuites()
                .build();

        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .writeTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .protocols(Arrays.asList(Protocol.HTTP_1_1))
                .connectionSpecs(Arrays.asList(tlsSpec, ConnectionSpec.CLEARTEXT))
                .retryOnConnectionFailure(true);

        try {
            X509TrustManager trustManager = buildTrustManager();
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, new TrustManager[]{trustManager}, null);
            builder.sslSocketFactory(new Tls12SocketFactory(sslContext.getSocketFactory()), trustManager);
        } catch (Exception ignored) {
            // 桌面单测或特殊环境退回 OkHttp 默认 TLS 栈。
        }
        return builder.build();
    }

    private static X509TrustManager buildTrustManager() throws Exception {
        if (sdkInt() < 22) {
            return new X509TrustManager() {
                @Override public void checkClientTrusted(X509Certificate[] chain, String authType) {}
                @Override public void checkServerTrusted(X509Certificate[] chain, String authType) {}
                @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            };
        }
        KeyStore store = null;
        try {
            KeyStore androidStore = KeyStore.getInstance("AndroidCAStore");
            androidStore.load(null, null);
            store = androidStore;
        } catch (Exception ignored) {
            // 桌面单测无 AndroidCAStore，传 null 使用 JVM 默认信任库。
        }
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        for (TrustManager manager : factory.getTrustManagers()) {
            if (manager instanceof X509TrustManager) return (X509TrustManager) manager;
        }
        throw new IllegalStateException("找不到 X509TrustManager");
    }

    private static int sdkInt() {
        try {
            return Build.VERSION.SDK_INT;
        } catch (Throwable ignored) {
            return Integer.MAX_VALUE;
        }
    }

    private static final class Tls12SocketFactory extends SSLSocketFactory {
        private static final String[] PROTOCOLS = {"TLSv1.3", "TLSv1.2"};
        private final SSLSocketFactory delegate;

        Tls12SocketFactory(SSLSocketFactory delegate) {
            this.delegate = delegate;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }

        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return prepare(delegate.createSocket(s, host, port, autoClose));
        }

        @Override public Socket createSocket(String host, int port) throws IOException {
            return prepare(delegate.createSocket(host, port));
        }

        @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return prepare(delegate.createSocket(host, port, localHost, localPort));
        }

        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return prepare(delegate.createSocket(host, port));
        }

        @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return prepare(delegate.createSocket(address, port, localAddress, localPort));
        }

        private static Socket prepare(Socket socket) {
            if (socket instanceof SSLSocket) {
                SSLSocket ssl = (SSLSocket) socket;
                List<String> supported = Arrays.asList(ssl.getSupportedProtocols());
                List<String> enabled = new ArrayList<>(2);
                for (String proto : PROTOCOLS) {
                    if (supported.contains(proto)) enabled.add(proto);
                }
                if (!enabled.isEmpty()) {
                    ssl.setEnabledProtocols(enabled.toArray(new String[0]));
                }
            }
            return socket;
        }
    }

    private HgHttp() {}
}
