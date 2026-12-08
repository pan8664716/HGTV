// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 账号资料 + 四类列表；某一类失败只记 errors，不影响其他类。 */
public final class AccountSnapshot {
    private final AccountProfileInfo profile;
    private final List<AccountFavoriteItem> favorites;
    private final List<AccountHistoryItem> history;
    private final List<AccountLikeItem> likes;
    private final List<AccountReserveItem> reserves;
    private final Map<String, String> errors;

    public AccountSnapshot(
        AccountProfileInfo profile,
        List<AccountFavoriteItem> favorites,
        List<AccountHistoryItem> history,
        List<AccountLikeItem> likes,
        List<AccountReserveItem> reserves,
        Map<String, String> errors
    ) {
        this.profile = profile;
        this.favorites = copy(favorites);
        this.history = copy(history);
        this.likes = copy(likes);
        this.reserves = copy(reserves);
        this.errors = errors == null || errors.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(errors));
    }

    private static <T> List<T> copy(List<T> source) {
        return source == null || source.isEmpty()
            ? Collections.<T>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(source));
    }

    public AccountProfileInfo getProfile() { return profile; }
    public List<AccountFavoriteItem> getFavorites() { return favorites; }
    public List<AccountHistoryItem> getHistory() { return history; }
    public List<AccountLikeItem> getLikes() { return likes; }
    public List<AccountReserveItem> getReserves() { return reserves; }
    public Map<String, String> getErrors() { return errors; }
    public boolean isUsable() { return profile != null; }
}
