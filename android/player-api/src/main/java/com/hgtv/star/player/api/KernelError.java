// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内核上报的统一错误事实。
 *
 * <p>只描述“发生了什么”，不决定“页面该显示什么”。重试、降档、换域、切内核
 * 都由宿主 / 页面根据 canonical code 决策。</p>
 */
public final class KernelError {
    private final String canonicalCode;
    private final String stage;
    private final String message;
    private final boolean retryable;
    private final Integer httpStatus;
    private final String upstreamCode;
    private final String upstreamMessage;
    private final Throwable cause;
    private final Map<String, String> diagnostics;

    private KernelError(Builder builder) {
        this.canonicalCode = builder.canonicalCode == null
                ? KernelErrorCode.PLAYER_UNKNOWN
                : builder.canonicalCode;
        this.stage = builder.stage == null ? "" : builder.stage;
        this.message = builder.message;
        this.retryable = builder.retryable;
        this.httpStatus = builder.httpStatus;
        this.upstreamCode = builder.upstreamCode;
        this.upstreamMessage = builder.upstreamMessage;
        this.cause = builder.cause;
        this.diagnostics = Collections.unmodifiableMap(new LinkedHashMap<>(builder.diagnostics));
    }

    public String canonicalCode() {
        return canonicalCode;
    }

    public String stage() {
        return stage;
    }

    public String message() {
        return message;
    }

    public boolean retryable() {
        return retryable;
    }

    public Integer httpStatus() {
        return httpStatus;
    }

    public String upstreamCode() {
        return upstreamCode;
    }

    public String upstreamMessage() {
        return upstreamMessage;
    }

    public Throwable cause() {
        return cause;
    }

    public Map<String, String> diagnostics() {
        return diagnostics;
    }

    @Override
    public String toString() {
        return "KernelError{" +
                "code='" + canonicalCode + '\'' +
                ", stage='" + stage + '\'' +
                ", message='" + message + '\'' +
                ", retryable=" + retryable +
                ", httpStatus=" + httpStatus +
                ", upstreamCode='" + upstreamCode + '\'' +
                '}';
    }

    public static Builder builder(String canonicalCode) {
        return new Builder(canonicalCode);
    }

    public static KernelError of(String canonicalCode, String message, Throwable cause) {
        return builder(canonicalCode).message(message).cause(cause).build();
    }

    public static final class Builder {
        private final String canonicalCode;
        private String stage = "";
        private String message;
        private boolean retryable;
        private Integer httpStatus;
        private String upstreamCode;
        private String upstreamMessage;
        private Throwable cause;
        private final Map<String, String> diagnostics = new LinkedHashMap<>();

        private Builder(String canonicalCode) {
            this.canonicalCode = canonicalCode;
        }

        public Builder stage(String stage) {
            this.stage = stage;
            return this;
        }

        public Builder message(String message) {
            this.message = message;
            return this;
        }

        public Builder retryable(boolean retryable) {
            this.retryable = retryable;
            return this;
        }

        public Builder httpStatus(Integer httpStatus) {
            this.httpStatus = httpStatus;
            return this;
        }

        public Builder upstreamCode(String upstreamCode) {
            this.upstreamCode = upstreamCode;
            return this;
        }

        public Builder upstreamMessage(String upstreamMessage) {
            this.upstreamMessage = upstreamMessage;
            return this;
        }

        public Builder cause(Throwable cause) {
            this.cause = cause;
            return this;
        }

        public Builder diagnostic(String name, String value) {
            if (name != null && value != null) {
                diagnostics.put(name, value);
            }
            return this;
        }

        public KernelError build() {
            return new KernelError(this);
        }
    }
}
