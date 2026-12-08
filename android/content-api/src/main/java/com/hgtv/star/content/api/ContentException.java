// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 插件抛给宿主的唯一异常；错误码跨平台稳定。 */
public class ContentException extends Exception {
    public static final String UNAVAILABLE = "UNAVAILABLE";
    public static final String AUTH = "AUTH";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String RATE_LIMIT = "RATE_LIMIT";
    public static final String NETWORK = "NETWORK";
    public static final String PARSE = "PARSE";
    public static final String UNSUPPORTED = "UNSUPPORTED";
    public static final String PLUGIN = "PLUGIN";

    private final String code;
    private final int httpStatus;
    private final boolean retryable;
    private final String upstreamCode;

    public ContentException(
        String code,
        String message,
        int httpStatus,
        boolean retryable,
        String upstreamCode,
        Throwable cause
    ) {
        super(message, cause);
        this.code = code == null || code.isEmpty() ? UNAVAILABLE : code;
        this.httpStatus = httpStatus;
        this.retryable = retryable;
        this.upstreamCode = upstreamCode == null ? "" : upstreamCode;
    }

    public static ContentException of(String code, String message) {
        return new ContentException(code, message, 0, false, "", null);
    }

    public static ContentException retryable(String code, String message) {
        return new ContentException(code, message, 0, true, "", null);
    }

    public static ContentException wrap(Throwable error) {
        if (error instanceof ContentException) return (ContentException) error;
        String message = error == null || error.getMessage() == null
            ? "内容平台请求失败"
            : error.getMessage();
        return new ContentException(PLUGIN, message, 0, false, "", error);
    }

    public String getCode() { return code; }
    public int getHttpStatus() { return httpStatus; }
    public boolean isRetryable() { return retryable; }
    public String getUpstreamCode() { return upstreamCode; }
}
