// SPDX-License-Identifier: GPL-3.0-only
// Port of the signing profile used by never88gone/THLRedGuo (v1.0.0).
// The reference implementation is the source of truth for the current wire
// parameters: licence `646637794`, material
// `b23c2a470a20d105dc3f8c4438f8272ed46d6c89ffdcdedd5108698d26e9489d`,
// compact x-medusa protobuf, `8404 … 4001` x-gorgon prefix and timestamp-based
// x-ladon. Keep this file isolated from the older Go-derived path.
package com.hgtv.star.core

import java.io.ByteArrayOutputStream

/**
 * The four substitution profiles are the four 256-byte blocks of
 * [V5Constants.sbox]. The remaining fields mirror the recovered native
 * profiles embedded in the reference JS.
 */
private data class ReferenceCipherProfile(
    val scalar: Int,
    val permutation: IntArray,
    val shift: IntArray,
    val middle: IntArray,
)

private val referenceCipherProfiles = arrayOf(
    ReferenceCipherProfile(
        0xbbb5de72.toInt(),
        intArrayOf(2, 0, 3, 1),
        intArrayOf(8, 13, 6, 7, 0, 5, 10, 3, 12, 9, 2, 11, 4, 1, 14, 15),
        intArrayOf(2, 0, 3, 1),
    ),
    ReferenceCipherProfile(
        0xd4638d5b.toInt(),
        intArrayOf(1, 3, 2, 0),
        intArrayOf(4, 9, 2, 11, 12, 1, 6, 7, 8, 5, 14, 3, 0, 13, 10, 15),
        intArrayOf(1, 3, 2, 0),
    ),
    ReferenceCipherProfile(
        0x92a5f73b.toInt(),
        intArrayOf(3, 2, 1, 0),
        intArrayOf(12, 5, 2, 15, 8, 1, 14, 3, 4, 13, 10, 7, 0, 9, 6, 11),
        intArrayOf(3, 2, 1, 0),
    ),
    ReferenceCipherProfile(
        0x89f8a1c9.toInt(),
        intArrayOf(2, 3, 1, 0),
        intArrayOf(8, 5, 2, 3, 12, 1, 10, 11, 4, 9, 14, 7, 0, 13, 6, 15),
        intArrayOf(2, 3, 1, 0),
    ),
)

/** `outputBitToSourceBit` for the eight extraction planes. */
private val referencePlanes = arrayOf(
    intArrayOf(47, 6, 34, 19, 49, 56, 28, 13),
    intArrayOf(40, 7, 35, 20, 50, 57, 29, 14),
    intArrayOf(41, 0, 36, 21, 51, 58, 30, 15),
    intArrayOf(42, 1, 37, 22, 52, 59, 31, 8),
    intArrayOf(43, 2, 38, 23, 53, 60, 24, 9),
    intArrayOf(44, 3, 39, 16, 54, 61, 25, 10),
    intArrayOf(45, 4, 32, 17, 55, 62, 26, 11),
    intArrayOf(46, 5, 33, 18, 48, 63, 27, 12),
)

private fun Int.u8(): Int = this and 0xFF
private fun Byte.u8(): Int = this.toInt() and 0xFF

private fun referenceReadLe32(data: ByteArray, at: Int): Int =
    (data[at].u8()) or (data[at + 1].u8() shl 8) or
        (data[at + 2].u8() shl 16) or (data[at + 3].u8() shl 24)

private fun referencePutLe32(data: ByteArray, at: Int, value: Int) {
    data[at] = value.toByte()
    data[at + 1] = (value ushr 8).toByte()
    data[at + 2] = (value ushr 16).toByte()
    data[at + 3] = (value ushr 24).toByte()
}

/** Reference `rawChecksum`: seed 0, odd/even mixing, no rotation. */
private fun referenceRawChecksum(data: ByteArray, seed: Int = 0, count: Int = data.size): Int {
    var value = seed
    for (i in 0 until count) {
        val mix = if (i and 1 == 1) (value ushr 5) xor value else (value ushr 3) xor value
        val byte = if (i and 1 == 1) (data[i].u8() or (value shl 11)).inv()
        else data[i].u8() xor (value shl 7)
        value = byte xor mix
    }
    return value
}

/** Reference `Zi`: stream seed (SM3) and the four-byte XOR key. */
private fun referenceStreamSeed(material: ByteArray, nonce: Int): Pair<ByteArray, ByteArray> {
    val seed = sm3(material + le32(nonce) + material)
    val high = (nonce ushr 16) and 0xFF
    val mixed = (((high shl 11) or (nonce ushr 24)) xor (high ushr 5) xor high).inv()
    return seed to le32(mixed)
}

/** Reference `extract`: 31 bytes from the first 32 eight-byte words. */
private fun referenceExtract(data: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(31)
    for (plane in referencePlanes) {
        for (word in 0 until data.size / 8) {
            var value = 0
            for (bit in 0 until 8) {
                val source = plane[bit]
                value = value or
                    (((data[word * 8 + source / 8].u8() ushr (source and 7)) and 1) shl bit)
            }
            out.write(value)
            if (out.size() == 31) return out.toByteArray()
        }
    }
    return out.toByteArray()
}

/** Reference `embed`: write the 31 cipher bytes back into the source bits. */
private fun referenceEmbed(data: ByteArray, coded: ByteArray): ByteArray {
    val output = data.copyOf()
    var index = 0
    for (plane in referencePlanes) {
        for (word in 0 until data.size / 8) {
            for (bit in 0 until 8) {
                val source = plane[bit]
                val at = word * 8 + source / 8
                val mask = 1 shl (source and 7)
                val value = (coded[index].u8() ushr bit) and 1
                output[at] = ((output[at].u8() and mask.inv()) or (value shl (source and 7))).toByte()
            }
            index++
            if (index == 31) return output
        }
    }
    return output
}

private fun referenceExpand(key: ByteArray, box: IntArray, scalar: Int): IntArray {
    val output = IntArray(48)
    for (i in 0 until 16) output[i] = key[i].u8() xor ((scalar ushr ((i % 4) * 8)) and 0xFF)
    var counter = 8
    for (word in 4 until 12) {
        val previous = 4 * (word - 1)
        var a = output[previous]
        var b = output[previous + 1]
        var c = output[previous + 2]
        var d = output[previous + 3]
        if (word % 4 == 0) {
            val rotated = (scalar ushr (counter and 24)) and 0xFF
            val nextA = rotated xor box[b]
            val nextB = box[c]
            val nextC = box[d]
            val nextD = box[a]
            a = nextA; b = nextB; c = nextC; d = nextD
        }
        counter += 2
        output[previous + 4] = a xor output[previous - 12]
        output[previous + 5] = b xor output[previous - 11]
        output[previous + 6] = c xor output[previous - 10]
        output[previous + 7] = d xor output[previous - 9]
    }
    return output
}

private fun referenceBlock(data: ByteArray, key: ByteArray, profileIndex: Int): ByteArray {
    val profile = referenceCipherProfiles[profileIndex]
    val box = IntArray(256) { V5Constants.sbox[profileIndex * 256 + it].u8() }
    val keys = referenceExpand(key, box, profile.scalar)
    val state = IntArray(16) { data[it].u8() }
    fun add(start: Int) {
        for (r in 0 until 4) for (c in 0 until 4) {
            state[r * 4 + c] = state[r * 4 + c] xor keys[(start + r) * 4 + profile.permutation[c]]
        }
    }
    add(0)
    for (round in 1..2) {
        val shifted = IntArray(16) { box[state[profile.shift[it]]] }
        shifted.copyInto(state)
        if (round == 1) {
            val old = state.copyOf()
            for (i in 0 until 16) state[i] = old[(i / 4) * 4 + profile.middle[i % 4]]
            fun twice(v: Int): Int = ((v shl 1) xor (if (v and 128 != 0) 27 else 0)) and 0xFF
            for (c in 0 until 4) {
                val total = state[c] xor state[4 + c] xor state[8 + c] xor state[12 + c]
                val first = state[c]
                for (r in 0 until 3) {
                    state[r * 4 + c] = state[r * 4 + c] xor
                        total xor twice(state[r * 4 + c] xor state[(r + 1) * 4 + c])
                }
                state[12 + c] = state[12 + c] xor total xor twice(state[12 + c] xor first)
            }
        }
        add(round * 4)
    }
    for (r in 0 until 4) for (c in 0 until 4) {
        state[r * 4 + c] = state[r * 4 + c] xor keys[(4 + r) * 4 + c]
    }
    return ByteArray(16) { state[it].toByte() }
}

private fun referenceCipher(
    data: ByteArray,
    key: ByteArray,
    iv: ByteArray,
    profileIndex: Int,
): ByteArray {
    val padding = 16 - data.size % 16
    val input = data + ByteArray(padding) { padding.toByte() }
    val out = ByteArrayOutputStream(input.size)
    var previous = iv
    var offset = 0
    while (offset < input.size) {
        val block = ByteArray(16) { (input[offset + it].u8() xor previous[it].u8()).toByte() }
        previous = referenceBlock(block, key, profileIndex)
        out.write(previous)
        offset += 16
    }
    return out.toByteArray()
}

private fun referenceVarint(value: Long): ByteArray {
    var n = value
    val out = ByteArrayOutputStream()
    while (n > 127) {
        out.write(((n and 127) or 128).toInt())
        n = n ushr 7
    }
    out.write(n.toInt())
    return out.toByteArray()
}

/** `profileInteger`: protobuf field, zig-zag value. */
private fun referenceInteger(field: Int, value: Int): ByteArray =
    referenceVarint((field shl 3).toLong()) +
        referenceVarint((((value shl 1) xor (value shr 31)).toLong() and 0xFFFFFFFFL))

/** `profileBytes`: protobuf field, length-delimited. */
private fun referenceBytes(field: Int, value: ByteArray): ByteArray =
    referenceVarint(((field shl 3) or 2).toLong()) + referenceVarint(value.size.toLong()) + value

internal object ReferenceV5Signer {
    const val aid = "8662"
    val license: String get() = V5Constants.license
    val sdkVersion: String get() = V5Constants.sdkVersion
    val material: ByteArray get() = V5Constants.signKey
    val magic: ByteArray get() = V5Constants.magic

    /** `x-medusa` for the compact profile used by the reference build. */
    fun medusa(
        url: String,
        body: ByteArray?,
        epoch: Int,
        deviceId: String,
        randoms: LongArray,
        counter: Int,
    ): String {
        require(randoms.size == 3)
        val query = url.substringAfter('?')
        val bodyHash = body?.let { digest("MD5", it) } ?: ByteArray(16)
        val queryHash = sm3(query.toByteArray())
        val selector = (
            medusaAP(
                queryHash + bodyHash + le32(epoch),
                539167016L,
                6, 4, 12, 7,
            ) and 15
            ).toInt()
        val digest = medusaTail(
            medusaCoreAlgorithm(queryHash + bodyHash + le32(epoch), selector, epoch),
            DigestChecks(exception = 1, gapEqual16 = 1, configCount = 1),
        )
        val state = referenceInteger(1, counter) +
            referenceInteger(2, 694367) +
            referenceInteger(3, 694367) +
            referenceInteger(5, 694367)
        val proto = referenceBytes(1, magic) +
            referenceInteger(2, 5) +
            referenceInteger(3, randoms[0].toInt()) +
            referenceBytes(4, aid.toByteArray()) +
            referenceBytes(5, deviceId.toByteArray()) +
            referenceBytes(6, license.toByteArray()) +
            referenceBytes(8, sdkVersion.toByteArray()) +
            referenceInteger(9, V5Constants.gorgonSdkVersion) +
            referenceBytes(10, ByteArray(8)) +
            referenceInteger(12, epoch) +
            referenceBytes(13, digest) +
            referenceBytes(14, queryHash.copyOf(6)) +
            referenceBytes(15, state) +
            referenceInteger(17, epoch) +
            referenceInteger(21, V5Constants.field21)
        return packet(proto, query, randoms, epoch, digest)
    }

    private fun packet(
        proto: ByteArray,
        query: String,
        randoms: LongArray,
        epoch: Int,
        digest: ByteArray,
    ): String {
        val queryHash = sm3(query.toByteArray())
        val nonce = randoms[1].toInt()
        val (streamSeed, streamKey) = referenceStreamSeed(material, nonce)
        val prefix = ByteArray(8)
        val body = (prefix + xmxorReference(proto, streamSeed)).reversedArray()
        for (i in body.indices) body[i] = (body[i].u8() xor streamKey[3 - (i and 3)].u8()).toByte()

        val flags = ((queryHash[0].u8() and 63) shl 14) or
            0x18000001 or
            ((digest[0].u8() and 63) shl 8)
        val head = ByteArray(9)
        head[0] = (referenceRawChecksum(material) and 0xFF).toByte()
        referencePutLe32(head, 1, randoms[2].toInt())
        referencePutLe32(head, 5, flags)
        val tail = le32(nonce)
        val data = head + body + tail.copyOfRange(2, 4)
        val extracted = referenceExtract(data)
        val coded = referenceCipher(
            extracted,
            digest("MD5", material.copyOfRange(0, 16)),
            digest("MD5", material.copyOfRange(16, 32)),
            epoch and 3,
        )
        val header = ByteArray(20)
        referencePutLe32(header, 0, 5)
        magic.copyInto(header, 4)
        for (i in 0 until 20 step 4) {
            referencePutLe32(header, i, referenceReadLe32(header, i) xor epoch)
        }
        val meta = ByteArray(4)
        meta[0] = (nonce and 0xFF).toByte()
        meta[1] = ((nonce ushr 8) and 0xFF).toByte()
        meta[3] = (coded.size - 31).toByte()
        val output = header + meta + coded.copyOfRange(31, coded.size) + referenceEmbed(data, coded)
        return output.base64()
    }

    /** `x-gorgon` for the v5 profile: SDK 67764992 and the `4001` flag. */
    fun gorgon(query: String, body: ByteArray?, ts: Int, nonce: Int): String {
        val bodyHash = body?.let { digest("MD5", it) } ?: ByteArray(16)
        val input = digest("MD5", query.toByteArray()).copyOf(4) +
            bodyHash.copyOf(4) + ByteArray(4) +
            le32(V5Constants.gorgonSdkVersion) + be32(ts)
        val key = intArrayOf(0x4a, 0x40, 0x16, (nonce ushr 8) and 255, 0x47, 0x6c, 1, nonce and 255)
        val s = IntArray(256) { it }
        var j = 0
        for (i in 0..255) {
            j = (j + s[i] + key[i % 8]) and 255
            s[i] = s[j]
        }
        j = 0
        val out = ByteArray(input.size) { n ->
            val i = n + 1
            j += s[i]
            val y = s[j and 255]
            s[i] = y
            (input[n].u8() xor s[(y + y) and 255]).toByte()
        }
        for (i in out.indices) {
            val value = ((out[i].u8() ushr 4) or (out[i].u8() shl 4)) and 255
            val next = out[if (i + 1 < out.size) i + 1 else 0].u8()
            val reversed = Integer.reverse((next xor value) and 255) ushr 24
            out[i] = (reversed xor 20).inv().toByte()
        }
        return (hex("8404") + byteArrayOf(nonce.toByte(), (nonce ushr 8).toByte(), 0x40, 1) + out).hex()
    }

    fun ladon(ts: Int): String = be32(ts).base64()
    fun argus(ts: Int): String = le32(ts).base64()
}

/** Reference `Xi`: same transform as [xmxor], kept local to avoid name clashes. */
private fun xmxorReference(data: ByteArray, key: ByteArray): ByteArray {
    val encoded = IntArray(data.size)
    for (i in data.indices) {
        val at = (i * 4) and 28
        val d0 = key[at].u8()
        val d1 = key[at + 1].u8()
        val v = data[i].u8()
        var d2 = (((v shl 4) or (v ushr 4)) and 255) + d0
        d2 = d2.inv() xor d1
        d2 = (((d2 and 255) shl 3) or ((d2 and 255) ushr 5)) and 255
        d2 = (d2 + d1) and 255
        d2 = (d2 xor d0) and 255
        encoded[data.size - i - 1] = d2.inv() and 255
    }
    val last = encoded.last() xor encoded[encoded.size - 2]
    val first = encoded[0]
    encoded[0] = (last.inv() + first) and 255
    encoded[1] = ((encoded[0] xor encoded.last() xor 254) + encoded[1]) and 255
    encoded[2] = (encoded[2] +
        ((last - first) xor (((encoded[1] shl 3) or (encoded[1] ushr 5)) and 255) xor 2)) and 255
    for (i in 0 until encoded.size - 4) {
        val temp = ((((encoded[i + 2] shl 3) or (encoded[i + 2] ushr 5)) and 255) xor
            encoded[i + 1] xor (i + 3)) and 255
        encoded[i + 3] = (temp.inv() + encoded[i + 3]) and 255
    }
    encoded[encoded.size - 1] = encoded.last() xor encoded[encoded.size - 2]
    encoded[0] = ((encoded[0] xor encoded[1]) + encoded.drop(1).sum()) and 255
    return encoded.map { it.toByte() }.toByteArray()
}
