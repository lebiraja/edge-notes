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

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteOrder

/** Decodes any audio Android can play into the app's 16 kHz mono WAV format, streaming. */
object AudioImport {
  fun toWav(context: Context, uri: Uri, target: File) {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
      extractor.setDataSource(context, uri, null)
      val track =
        (0 until extractor.trackCount).firstOrNull {
          extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("No audio in this file")
      extractor.selectTrack(track)
      val format = extractor.getTrackFormat(track)
      format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
      codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      codec.configure(format, null, null, 0)
      codec.start()
      Wav.Writer(target).use { out -> decode(extractor, codec, format, out) }
    } finally {
      runCatching { codec?.stop() }
      codec?.release()
      extractor.release()
    }
  }

  private fun decode(
    extractor: MediaExtractor,
    codec: MediaCodec,
    input: MediaFormat,
    out: Wav.Writer,
  ) {
    var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    var resampler = Resampler(input.getInteger(MediaFormat.KEY_SAMPLE_RATE))
    val info = MediaCodec.BufferInfo()
    var inputDone = false
    while (true) {
      if (!inputDone) {
        val i = codec.dequeueInputBuffer(TIMEOUT_US)
        if (i >= 0) {
          val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
          if (n < 0) {
            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
          } else {
            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
            extractor.advance()
          }
        }
      }
      val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
      if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
        channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        resampler = Resampler(codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE))
      } else if (o >= 0) {
        val pcm = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
        pcm.position(info.offset).limit(info.offset + info.size)
        val shorts = pcm.asShortBuffer()
        val mono =
          FloatArray(shorts.remaining() / channels) {
            var sum = 0
            repeat(channels) { sum += shorts.get() }
            sum / channels.toFloat()
          }
        codec.releaseOutputBuffer(o, false)
        val samples = resampler.process(mono)
        out.write(samples, samples.size)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
      }
    }
  }

  private const val TIMEOUT_US = 10_000L
}

/** Streaming resampler to 16 kHz: averages when going down (limits aliasing), else interpolates. */
class Resampler(from: Int) {
  private val step = from / Wav.RATE.toDouble()
  private var pending = FloatArray(0)
  private var position = 0.0

  fun process(input: FloatArray): ShortArray {
    val data = pending + input
    val out = ShortArray(((data.size - position) / step).toInt().coerceAtLeast(0) + 1)
    var n = 0
    while (true) {
      val start = position.toInt()
      val end = maxOf(start + 1, (position + step).toInt())
      if (end >= data.size) break
      val value =
        if (step > 1.0) {
          var sum = 0f
          for (i in start until end) sum += data[i]
          sum / (end - start)
        } else {
          val f = (position - start).toFloat()
          data[start] * (1 - f) + data[start + 1] * f
        }
      out[n++] = value.toInt().coerceIn(-32768, 32767).toShort()
      position += step
    }
    val used = position.toInt().coerceAtMost(data.size)
    pending = data.copyOfRange(used, data.size)
    position -= used
    return out.copyOf(n)
  }
}
