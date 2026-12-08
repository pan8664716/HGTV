// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 通用账号资料；平台没有账号能力时不实现 AccountProvider。 */
public final class AccountProfileInfo {
    private final String userId;
    private final String nickname;
    private final String avatar;
    private final String displayId;
    private final String signature;
    private final Integer follows;
    private final Integer fans;
    private final Integer likes;
    private final boolean anonymous;

    public AccountProfileInfo(
        String userId,
        String nickname,
        String avatar,
        String displayId,
        String signature,
        Integer follows,
        Integer fans,
        Integer likes,
        boolean anonymous
    ) {
        this.userId = userId == null ? "" : userId;
        this.nickname = nickname == null ? "" : nickname;
        this.avatar = avatar == null ? "" : avatar;
        this.displayId = displayId == null ? "" : displayId;
        this.signature = signature == null ? "" : signature;
        this.follows = follows;
        this.fans = fans;
        this.likes = likes;
        this.anonymous = anonymous;
    }

    public String getUserId() { return userId; }
    public String getNickname() { return nickname; }
    public String getAvatar() { return avatar; }
    public String getDisplayId() { return displayId; }
    public String getSignature() { return signature; }
    public Integer getFollows() { return follows; }
    public Integer getFans() { return fans; }
    public Integer getLikes() { return likes; }
    public boolean isAnonymous() { return anonymous; }
}
