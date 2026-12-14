// SPDX-License-Identifier: MIT
package com.hgtv.star.content.api;

/** 宿主注入的日志出口；插件不得直接写 Logcat。 */
public interface ProviderLogger {
    void log(String tag, String message, Throwable error);
}
