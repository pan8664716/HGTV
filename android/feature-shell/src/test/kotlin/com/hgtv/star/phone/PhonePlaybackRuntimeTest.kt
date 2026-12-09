// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.player.api.PlaybackPlayer
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PhonePlaybackRuntimeTest {
    @Test
    fun `activate transfers current pointer without releasing prior player`() {
        val runtime = PhonePlaybackRuntime(library = { throw IllegalStateException("not used") })
        val first = player(releaseCount = AtomicInteger())
        val second = player(releaseCount = AtomicInteger())

        runtime.activate(first)
        runtime.activate(second)

        assertSame(second, runtime.peekPlayer())
        assertEquals(0, releaseCount(first).get())
    }

    @Test
    fun `deactivate clears only matching player`() {
        val runtime = PhonePlaybackRuntime(library = { throw IllegalStateException("not used") })
        val player = player(releaseCount = AtomicInteger())
        val other = player(releaseCount = AtomicInteger())
        runtime.activate(player)

        runtime.deactivate(other)
        assertSame(player, runtime.peekPlayer())

        runtime.deactivate(player)
        assertNull(runtime.peekPlayer())
        assertEquals(0, releaseCount(player).get())
    }

    @Test
    fun `releaseForExit releases active player and clears pointer`() {
        val runtime = PhonePlaybackRuntime(library = { throw IllegalStateException("not used") })
        val count = AtomicInteger()
        val player = player(releaseCount = count)
        runtime.activate(player)

        runtime.releaseForExit()

        assertNull(runtime.peekPlayer())
        assertEquals(1, count.get())
    }

    private fun releaseCount(player: PlaybackPlayer): AtomicInteger {
        val handler = Proxy.getInvocationHandler(player) as InvocationRecorder
        return handler.releaseCount
    }

    private fun player(releaseCount: AtomicInteger): PlaybackPlayer {
        val recorder = InvocationRecorder(releaseCount)
        return Proxy.newProxyInstance(
            PlaybackPlayer::class.java.classLoader,
            arrayOf(PlaybackPlayer::class.java),
            recorder,
        ) as PlaybackPlayer
    }

    private class InvocationRecorder(
        val releaseCount: AtomicInteger,
    ) : InvocationHandler {
        override fun invoke(proxy: Any, method: Method, args: Array<out Any>?): Any? {
            return when (method.name) {
                "release" -> {
                    releaseCount.incrementAndGet()
                    null
                }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                "toString" -> "PlaybackPlayer@${System.identityHashCode(proxy)}"
                else -> {
                    val type = method.returnType
                    when (type) {
                        Boolean::class.java -> false
                        Int::class.java -> 0
                        Long::class.java -> 0L
                        Float::class.java -> 0f
                        Double::class.java -> 0.0
                        else -> null
                    }
                }
            }
        }
    }
}
