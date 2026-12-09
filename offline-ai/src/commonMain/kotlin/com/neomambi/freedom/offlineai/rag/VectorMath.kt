// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.rag

import kotlin.math.sqrt

object VectorMath {

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom == 0f) 0f else dot / denom
    }

    fun normalize(vector: FloatArray): FloatArray {
        var sum = 0f
        for (v in vector) sum += v * v
        if (sum == 0f) return vector
        val norm = sqrt(sum)
        val out = FloatArray(vector.size)
        for (i in vector.indices) out[i] = vector[i] / norm
        return out
    }

    fun toBytes(vector: FloatArray): ByteArray {
        val out = ByteArray(vector.size * 4)
        var idx = 0
        for (v in vector) {
            val bits = v.toRawBits()
            out[idx++] = (bits and 0xff).toByte()
            out[idx++] = ((bits ushr 8) and 0xff).toByte()
            out[idx++] = ((bits ushr 16) and 0xff).toByte()
            out[idx++] = ((bits ushr 24) and 0xff).toByte()
        }
        return out
    }

    fun fromBytes(bytes: ByteArray): FloatArray {
        val out = FloatArray(bytes.size / 4)
        var idx = 0
        for (i in out.indices) {
            val b0 = bytes[idx++].toInt() and 0xff
            val b1 = bytes[idx++].toInt() and 0xff
            val b2 = bytes[idx++].toInt() and 0xff
            val b3 = bytes[idx++].toInt() and 0xff
            val bits = (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
            out[i] = Float.fromBits(bits)
        }
        return out
    }
}
