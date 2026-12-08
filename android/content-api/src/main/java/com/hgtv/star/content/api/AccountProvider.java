// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.List;

/** 可选：账号资料、收藏 / 历史 / 预约读写。登录流程由宿主 UI 负责。 */
public interface AccountProvider {
    /** 账号页 tab；返回空表时宿主使用内置四栏。 */
    default List<AccountTabDescriptor> accountTabs() throws ContentException {
        return Collections.emptyList();
    }

    AccountSnapshot snapshot(AccountRequest request) throws ContentException;

    boolean setFavorite(String mediaId, boolean add) throws ContentException;

    boolean setReservation(String mediaId, boolean reserved) throws ContentException;

    boolean deleteHistory(String mediaId) throws ContentException;

    boolean uploadProgress(ProgressUpdate update) throws ContentException;
}
