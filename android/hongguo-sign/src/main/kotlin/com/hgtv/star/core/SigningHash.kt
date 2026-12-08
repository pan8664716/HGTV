// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * SM3（GB/T 32905-2016）。
 *
 * 红果签名只在这里使用；放在插件模块里，避免把 BouncyCastle 带进宿主 APK。
 */
fun sm3(value: ByteArray): ByteArray {
    val bitLength = value.size.toLong() * 8L
    val paddedSize = ((value.size + 9 + 63) / 64) * 64
    val data = ByteArray(paddedSize)
    value.copyInto(data)
    data[value.size] = 0x80.toByte()
    for (i in 0 until 8) {
        data[paddedSize - 1 - i] = (bitLength ushr (8 * i)).toByte()
    }

    var a = 0x7380166f
    var b = 0x4914b2b9
    var c = 0x172442d7
    var d = 0xda8a0600.toInt()
    var e = 0xa96f30bc.toInt()
    var f = 0x163138aa
    var g = 0xe38dee4d.toInt()
    var h = 0xb0fb0e4e.toInt()
    val w = IntArray(68)
    val w1 = IntArray(64)

    var offset = 0
    while (offset < data.size) {
        for (j in 0 until 16) {
            val at = offset + j * 4
            w[j] = ((data[at].toInt() and 0xff) shl 24) or
                ((data[at + 1].toInt() and 0xff) shl 16) or
                ((data[at + 2].toInt() and 0xff) shl 8) or
                (data[at + 3].toInt() and 0xff)
        }
        for (j in 16 until 68) {
            w[j] = p1(w[j - 16] xor w[j - 9] xor rotl(w[j - 3], 15)) xor
                rotl(w[j - 13], 7) xor w[j - 6]
        }
        for (j in 0 until 64) {
            w1[j] = w[j] xor w[j + 4]
        }

        var aa = a
        var bb = b
        var cc = c
        var dd = d
        var ee = e
        var ff = f
        var gg = g
        var hh = h
        for (j in 0 until 64) {
            val t = if (j < 16) 0x79cc4519 else 0x7a879d8a
            val ss1 = rotl((rotl(aa, 12) + ee + rotl(t, j and 31)).toInt(), 7)
            val ss2 = ss1 xor rotl(aa, 12)
            val tt1 = (ffj(j, aa, bb, cc) + dd + ss2 + w1[j]).toInt()
            val tt2 = (ggj(j, ee, ff, gg) + hh + ss1 + w[j]).toInt()
            dd = cc
            cc = rotl(bb, 9)
            bb = aa
            aa = tt1
            hh = gg
            gg = rotl(ff, 19)
            ff = ee
            ee = p0(tt2)
        }
        a = a xor aa
        b = b xor bb
        c = c xor cc
        d = d xor dd
        e = e xor ee
        f = f xor ff
        g = g xor gg
        h = h xor hh
        offset += 64
    }

    val out = ByteArray(32)
    val words = intArrayOf(a, b, c, d, e, f, g, h)
    for (i in words.indices) {
        out[i * 4] = (words[i] ushr 24).toByte()
        out[i * 4 + 1] = (words[i] ushr 16).toByte()
        out[i * 4 + 2] = (words[i] ushr 8).toByte()
        out[i * 4 + 3] = words[i].toByte()
    }
    return out
}

private fun rotl(value: Int, bits: Int): Int {
    val n = bits and 31
    if (n == 0) return value
    return (value shl n) or (value ushr (32 - n))
}

private fun p0(value: Int): Int = value xor rotl(value, 9) xor rotl(value, 17)

private fun p1(value: Int): Int = value xor rotl(value, 15) xor rotl(value, 23)

private fun ffj(j: Int, x: Int, y: Int, z: Int): Int =
    if (j < 16) x xor y xor z else (x and y) or (x and z) or (y and z)

private fun ggj(j: Int, x: Int, y: Int, z: Int): Int =
    if (j < 16) x xor y xor z else (x and y) or (x.inv() and z)
