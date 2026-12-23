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

package com.google.ai.edge.gallery.notes.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10

/** 16 kHz mono 16-bit WAV files. Length always comes from the file size, so a cut-off file reads. */
object Wav {
  const val RATE = 16000
  private const val HEADER = 44
  private const val BYTES_PER_SAMPLE = 2

  fun samples(file: File): Long = ((file.length() - HEADER) / BYTES_PER_SAMPLE).coerceAtLeast(0)

  fun durationMs(file: File): Long = samples(file) * 1000 / RATE

  /** Reads [count] samples from [from] as floats in [-1, 1], clipped to the end of the file. */
  fun read(file: File, from: Long, count: Int): FloatArray {
    val n = minOf(count.toLong(), samples(file) - from).coerceAtLeast(0).toInt()
    val bytes = ByteArray(n * BYTES_PER_SAMPLE)
    RandomAccessFile(file, "r").use {
      it.seek(HEADER + from * BYTES_PER_SAMPLE)
      it.readFully(bytes)
    }
    val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    return FloatArray(n) { shorts.get(it) / 32768f }
  }

  /** Loudness of the speech in dB below full scale, from up to a minute spread over the file. */
  fun speechLevel(file: File): Float {
    val seconds = (samples(file) / RATE).toInt().coerceAtLeast(1)
    val levels =
      (0 until seconds step (seconds / 60).coerceAtLeast(1))
        .map { s ->
          val audio = read(file, s.toLong() * RATE, RATE)
          audio.fold(0f) { sum, x -> sum + x * x } / audio.size.coerceAtLeast(1)
        }
        .sortedDescending()
    val loudest = levels.take((levels.size / 3).coerceAtLeast(1)).average()
    return (10 * log10(loudest + 1e-10)).toFloat()
  }

  fun write(file: File, samples: FloatArray) {
    Writer(file).use { w ->
      w.write(ShortArray(samples.size) { (samples[it] * 32767f).toInt().coerceIn(-32768, 32767).toShort() }, samples.size)
    }
  }

  fun repairHeader(file: File) {
    RandomAccessFile(file, "rw").use { writeHeader(it) }
  }

  private fun writeHeader(out: RandomAccessFile) {
    val dataBytes = (out.length() - HEADER).coerceAtLeast(0).toInt()
    val header = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
    header.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVEfmt ".toByteArray())
    header.putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * BYTES_PER_SAMPLE)
    header.putShort(BYTES_PER_SAMPLE.toShort()).putShort(16)
    header.put("data".toByteArray()).putInt(dataBytes)
    out.seek(0)
    out.write(header.array())
  }

  /** Streams samples to disk and keeps the header valid, so at most seconds are lost in a crash. */
  class Writer(file: File) : AutoCloseable {
    private val out = RandomAccessFile(file, "rw")
    private var sinceHeader = 0

    init {
      out.setLength(0)
      out.write(ByteArray(HEADER))
      writeHeader(out)
      out.seek(HEADER.toLong())
    }

    fun write(samples: ShortArray, count: Int) {
      val buffer = ByteBuffer.allocate(count * BYTES_PER_SAMPLE).order(ByteOrder.LITTLE_ENDIAN)
      buffer.asShortBuffer().put(samples, 0, count)
      out.write(buffer.array())
      sinceHeader += count
      if (sinceHeader >= RATE * 5) {
        sinceHeader = 0
        writeHeader(out)
        out.seek(out.length())
      }
    }

    override fun close() {
      writeHeader(out)
      out.fd.sync()
      out.close()
    }
  }
}
