// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Map;

/** 一次性局域网登录页的回调：凭据只在电视本机落盘，页面不回显。 */
public interface WebLoginCallback {
    /** 登录成功（凭据快照的键约定见 SessionProvider）。 */
    void onCredentials(Map<String, String> credentials);

    /** 页面超时未完成（电视侧据此提示重新打开）。 */
    void onExpired();
}
