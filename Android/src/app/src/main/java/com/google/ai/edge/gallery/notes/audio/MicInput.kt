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

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The phone's microphones as 16 kHz mono.
 *
 * CAMCORDER is the mode tuned for people away from the phone, and it combines several microphones.
 * On a Nothing Phone 2 it measured 46 dB louder than VOICE_RECOGNITION, which has no gain control.
 */
class MicInput : AutoCloseable {
  private val recorder: AudioRecord = open()
  private val decimator = Decimator()
  private val stereo = ShortArray(CAPTURE_RATE / 10 * 2)

  fun start() = recorder.startRecording()

  /** Blocks for about 100 ms of audio. */
  fun read(): ShortArray {
    val n = recorder.read(stereo, 0, stereo.size)
    if (n < 0) throw IllegalStateException("Microphone read failed ($n)")
    return decimator.process(FloatArray(n / 2) { (stereo[2 * it] + stereo[2 * it + 1]) / 2f })
  }

  override fun close() {
    runCatching { recorder.stop() }
    recorder.release()
  }

  @SuppressLint("MissingPermission")
  private fun open(): AudioRecord {
    for (source in listOf(MediaRecorder.AudioSource.CAMCORDER, MediaRecorder.AudioSource.MIC)) {
      val min =
        AudioRecord.getMinBufferSize(
          CAPTURE_RATE,
          AudioFormat.CHANNEL_IN_STEREO,
          AudioFormat.ENCODING_PCM_16BIT,
        )
      val record =
        AudioRecord(
          source,
          CAPTURE_RATE,
          AudioFormat.CHANNEL_IN_STEREO,
          AudioFormat.ENCODING_PCM_16BIT,
          maxOf(min, CAPTURE_RATE * 4),
        )
      if (record.state == AudioRecord.STATE_INITIALIZED) return record
      record.release()
      Log.w("MicInput", "Audio source $source is unavailable")
    }
    throw IllegalStateException("Microphone is unavailable")
  }

  private companion object {
    const val CAPTURE_RATE = Wav.RATE * Decimator.FACTOR
  }
}

/** 48 kHz to 16 kHz with a low-pass filter, so high sounds don't fold back as noise. */
class Decimator {
  private var pending = FloatArray(TAPS - 1)

  fun process(input: FloatArray): ShortArray {
    val data = pending + input
    val count = ((data.size - TAPS + 1).coerceAtLeast(0) + FACTOR - 1) / FACTOR
    val out =
      ShortArray(count) { o ->
        var sum = 0f
        for (i in 0 until TAPS) sum += FILTER[i] * data[o * FACTOR + i]
        sum.toInt().coerceIn(-32768, 32767).toShort()
      }
    pending = data.copyOfRange(count * FACTOR, data.size)
    return out
  }

  companion object {
    const val FACTOR = 3
    private const val TAPS = 63
    private const val CUTOFF = 7000.0 / 48000
    private val FILTER: FloatArray = run {
      val h =
        DoubleArray(TAPS) {
          val x = it - (TAPS - 1) / 2
          val sinc = if (x == 0) 2 * CUTOFF else sin(2 * PI * CUTOFF * x) / (PI * x)
          sinc * (0.54 - 0.46 * cos(2 * PI * it / (TAPS - 1)))
        }
      val total = h.sum()
      FloatArray(TAPS) { (h[it] / total).toFloat() }
    }
  }
}
