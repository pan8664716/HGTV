// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.content.platform

import com.hgtv.star.content.api.AccountSnapshot as SpiAccountSnapshot
import com.hgtv.star.core.AccountData
import com.hgtv.star.core.AccountFavorite
import com.hgtv.star.core.AccountHistory
import com.hgtv.star.core.AccountLike
import com.hgtv.star.core.AccountProfile
import com.hgtv.star.core.AccountReserve

/** 通用账号快照 → 现有 UI 账号模型。 */
fun SpiAccountSnapshot.toAccountData(): AccountData = AccountData(
    profile = profile?.let {
        AccountProfile(
            userId = it.userId,
            nickname = it.nickname,
            avatar = it.avatar,
            displayId = it.displayId,
            signature = it.signature,
            follows = it.follows,
            fans = it.fans,
            likes = it.likes,
            anonymous = it.isAnonymous,
        )
    },
    favorites = favorites.map {
        AccountFavorite(it.series.toSeries(), it.collectTime, it.episodes)
    },
    history = history.map {
        AccountHistory(
            series = it.series.toSeries(),
            episodeIndex = it.episodeIndex,
            episodeId = it.episodeId,
            updatedAt = it.updatedAt,
            episodes = it.episodes,
            position = it.position,
        )
    },
    likes = likes.map {
        AccountLike(it.series.toSeries(), it.updatedAt)
    },
    reserves = reserves.map {
        AccountReserve(it.series.toSeries(), it.updatedAt, it.isOnline)
    },
    errors = errors,
)
