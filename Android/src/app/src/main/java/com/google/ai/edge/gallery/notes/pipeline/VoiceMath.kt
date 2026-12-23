/*
 * Copyright 2026 Lebi Raja
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.notes.pipeline

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Vector helpers for speaker embeddings. Every returned vector has unit length. */
object VoiceMath {
  fun normalize(v: FloatArray): FloatArray {
    var sum = 0f
    for (x in v) sum += x * x
    val norm = sqrt(sum).coerceAtLeast(1e-6f)
    return FloatArray(v.size) { v[it] / norm }
  }

  /** Cosine similarity of two unit vectors. */
  fun similarity(a: FloatArray, b: FloatArray): Float {
    if (a.size != b.size) return -1f
    var dot = 0f
    for (i in a.indices) dot += a[i] * b[i]
    return dot
  }

  fun blend(a: FloatArray, weightA: Float, b: FloatArray, weightB: Float): FloatArray =
    normalize(FloatArray(a.size) { a[it] * weightA + b[it] * weightB })

  fun toBytes(v: FloatArray): ByteArray {
    val buffer = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    buffer.asFloatBuffer().put(v)
    return buffer.array()
  }

  fun fromBytes(bytes: ByteArray): FloatArray {
    val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(floats.remaining()) { floats.get(it) }
  }
}
