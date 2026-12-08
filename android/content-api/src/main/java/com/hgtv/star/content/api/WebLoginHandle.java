// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 一次性局域网登录页的句柄：手机扫码打开 {@link #url()}，用完即关。 */
public interface WebLoginHandle extends java.io.Closeable {
    String url();
}
