// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.hgtv.star.player.api.PlayerKernelBehavior;
import org.junit.Test;

public class KernelBehaviorContractTest {

    @Test
    public void unsupportedBehaviorIsRejectedExplicitly() {
        assertNotNull(KernelCompatibility.INSTANCE.behaviorProblem(
                PlayerKernelBehavior.builder().usesFactEvents(true).build()));
        assertNotNull(KernelCompatibility.INSTANCE.behaviorProblem(
                PlayerKernelBehavior.builder().reportsBuffering(false).build()));
        assertNotNull(KernelCompatibility.INSTANCE.behaviorProblem(
                PlayerKernelBehavior.builder().selfManagedAudioFocus(false).build()));
        assertNotNull(KernelCompatibility.INSTANCE.behaviorProblem(
                PlayerKernelBehavior.builder().selfManagedWakeLock(false).build()));
    }

    @Test
    public void implementedBehaviorFlagsAreAccepted() {
        assertNull(KernelCompatibility.INSTANCE.behaviorProblem(
                PlayerKernelBehavior.builder()
                        .reportsFirstFrame(false)
                        .requiresSurfaceBeforePrepare(true)
                        .seekBeforePrepare(false)
                        .emitsEndedOnStop(true)
                        .build()));
    }
}
