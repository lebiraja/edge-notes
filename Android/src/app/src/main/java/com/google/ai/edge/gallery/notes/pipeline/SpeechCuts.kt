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

import com.google.ai.edge.gallery.notes.audio.Wav

/** Turns speaker turns into pieces a speech model handles well. Units are samples. Pure logic. */
object SpeechCuts {
  data class Span(val start: Long, val end: Long, val voice: Long?)

  /** Extra audio on both sides, since detected turns often clip the first and last sound. */
  const val PAD = Wav.RATE / 4L
  private const val MAX_GAP = Wav.RATE * 1L
  private const val MIN_LENGTH = Wav.RATE * 3 / 10L
  /** Longer input makes the speech models worse. */
  private const val MAX_LENGTH = Wav.RATE * 20L
  private const val SEARCH = Wav.RATE * 2
  private const val FRAME = Wav.RATE / 10

  /** Joins neighbouring turns of one voice, so a sentence with a pause stays in one piece. */
  fun join(spans: List<Span>): List<Span> {
    val result = mutableListOf<Span>()
    for (span in spans.sortedBy { it.start }) {
      val last = result.lastOrNull()
      if (last != null && last.voice == span.voice && span.start - last.end <= MAX_GAP) {
        result[result.lastIndex] = last.copy(end = maxOf(last.end, span.end))
      } else {
        result += span
      }
    }
    return result.filter { it.end - it.start >= MIN_LENGTH }
  }

  /** Splits long speech at its quietest moments. [read] returns samples at (offset, count). */
  fun split(length: Long, read: (Long, Int) -> FloatArray): List<Pair<Long, Long>> {
    val parts = ((length + MAX_LENGTH - 1) / MAX_LENGTH).toInt().coerceAtLeast(1)
    val cuts = mutableListOf(0L)
    for (i in 1 until parts) {
      val from = length * i / parts - SEARCH
      val audio = read(from, SEARCH * 2)
      val frames = audio.size / FRAME
      val quietest =
        (0 until frames).minByOrNull { f ->
          var energy = 0f
          for (j in f * FRAME until (f + 1) * FRAME) energy += audio[j] * audio[j]
          energy
        }
      cuts += if (quietest == null) length * i / parts else from + quietest * FRAME + FRAME / 2
    }
    cuts += length
    return cuts.zipWithNext()
  }
}
