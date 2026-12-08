// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/** 可选：弹幕。 */
public interface DanmakuProvider {
    List<DanmakuItem> load(DanmakuRequest request) throws ContentException;
}
