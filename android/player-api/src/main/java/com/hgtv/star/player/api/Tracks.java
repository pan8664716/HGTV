// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Collections;
import java.util.List;

/** 轨道集合的最小视图。 */
public final class Tracks {
    public static final Tracks EMPTY = new Tracks(Collections.emptyList());

    public final List<TrackGroup> groups;

    public Tracks(List<TrackGroup> groups) {
        this.groups = groups == null ? Collections.emptyList() : groups;
    }

    public boolean isEmpty() {
        return groups.isEmpty();
    }

    public boolean isTypeSelected(int trackType) {
        for (TrackGroup group : groups) {
            if (group.type == trackType && group.isSelected) {
                return true;
            }
        }
        return false;
    }

    public static final class TrackGroup {
        public final int type;
        public final boolean isSelected;
        public final List<Format> formats;

        public TrackGroup(int type, boolean isSelected, List<Format> formats) {
            this.type = type;
            this.isSelected = isSelected;
            this.formats = formats == null ? Collections.emptyList() : formats;
        }

        public Format getTrackFormat(int index) {
            return index >= 0 && index < formats.size() ? formats.get(index) : null;
        }
    }
}
