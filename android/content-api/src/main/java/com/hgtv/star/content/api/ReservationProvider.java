// SPDX-License-Identifier: MIT
package com.hgtv.star.content.api;

/** 可选：预约 / 追更写入。 */
public interface ReservationProvider {
    boolean setReservation(ReservationRequest request) throws ContentException;
}
