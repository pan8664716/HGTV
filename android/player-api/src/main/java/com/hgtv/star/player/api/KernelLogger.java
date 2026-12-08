// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 宿主注入的日志出口。插件不要直接写 `android.util.Log`，否则动态内核的日志无法统一关停。 */
public interface KernelLogger {
    int DEBUG = 3;
    int INFO = 4;
    int WARN = 5;
    int ERROR = 6;

    void log(int level, String tag, String message, Throwable error);
}
