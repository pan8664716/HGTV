// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/** 可选：平台支持的登录方式。宿主按返回顺序展示，不写死扫码 / 手机号。 */
public interface LoginProvider {
    List<LoginMethod> loginMethods() throws ContentException;

    LoginSession begin(LoginRequest request) throws ContentException;
}
