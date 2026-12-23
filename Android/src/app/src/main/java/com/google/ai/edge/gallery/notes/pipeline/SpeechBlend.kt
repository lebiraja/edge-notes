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

import kotlin.math.ceil
import kotlin.math.exp

/** What one language model heard: its best token and how sure it was, for every 40 ms frame. */
class Track(val ids: IntArray, val confidence: FloatArray)

/**
 * Combines the English model with one Indian-language model. Each Indian-language model spells
 * English words in its own script, so the more confident of the two is used moment by moment.
 */
object SpeechBlend {
  private const val SWITCH_COST = 2f
  private const val SMOOTHING = 3f
  private const val MIN_FRAMES = 12

  class Result(val text: String, val hasIndic: Boolean)

  private class Word(val start: Int, var end: Int, val text: StringBuilder)

  /** The English model outputs one frame per 80 ms, half the rate of the others. */
  fun alignEnglish(track: Track) =
    Track(
      IntArray(track.ids.size * 2) { track.ids[it / 2] },
      FloatArray(track.confidence.size * 2) { track.confidence[it / 2] },
    )

  fun plain(track: Track, tokens: List<String>) =
    words(track, tokens).joinToString(" ") { it.text }.trim()

  fun blend(indic: Track, indicTokens: List<String>, english: Track, englishTokens: List<String>): Result {
    val inEnglish = path(smooth(indic.confidence), smooth(english.confidence))
    if (inEnglish.isEmpty()) return Result("", false)
    fun at(word: Word) = inEnglish[((word.start + word.end) / 2).coerceAtMost(inEnglish.size - 1)]
    val local = words(indic, indicTokens).filter { !at(it) }
    val latin = words(english, englishTokens).filter { at(it) }
    return Result(
      (local + latin).sortedBy { it.start }.joinToString(" ") { it.text }.trim(),
      local.isNotEmpty(),
    )
  }

  /** Frames where some Indian language fits better than English, and by how much in total. */
  class NonEnglish(val frames: List<Int>, val margin: Float)

  fun nonEnglish(indic: Collection<Track>, english: Track): NonEnglish {
    val smoothed = indic.map { smooth(it.confidence) }
    val best = FloatArray(smoothed.minOf { it.size }) { t -> smoothed.maxOf { it[t] } }
    val en = smooth(english.confidence)
    val path = path(best, en)
    val frames = path.indices.filter { !path[it] }
    if (frames.size < MIN_FRAMES) return NonEnglish(emptyList(), 0f)
    return NonEnglish(frames, frames.map { best[it] - en[it] }.sum())
  }

  /** True when no part of the piece sounds like anything but English. */
  fun clearlyEnglish(english: Track) =
    english.confidence.isNotEmpty() && smooth(english.confidence, 12f).min() > -0.15f

  private fun words(track: Track, tokens: List<String>): List<Word> {
    val words = mutableListOf<Word>()
    val blank = tokens.size - 1
    track.ids.forEachIndexed { t, id ->
      if (id == blank || (t > 0 && id == track.ids[t - 1])) return@forEachIndexed
      val token = tokens[id]
      if (token.startsWith('▁') || words.isEmpty()) {
        words += Word(t, t, StringBuilder(token.replace("▁", "")))
      } else {
        words.last().run {
          text.append(token)
          end = t
        }
      }
    }
    return words.filter { it.text.isNotEmpty() }
  }

  /** Best sequence of "is English" per frame, paying [SWITCH_COST] for every change. */
  private fun path(indic: FloatArray, english: FloatArray): BooleanArray {
    val n = minOf(indic.size, english.size)
    if (n == 0) return BooleanArray(0)
    val switched = Array(n) { BooleanArray(2) }
    var a = indic[0]
    var b = english[0]
    for (t in 1 until n) {
      switched[t][0] = b - SWITCH_COST > a
      switched[t][1] = a - SWITCH_COST > b
      val nextA = maxOf(a, b - SWITCH_COST) + indic[t]
      b = maxOf(b, a - SWITCH_COST) + english[t]
      a = nextA
    }
    var state = if (b > a) 1 else 0
    val out = BooleanArray(n)
    for (t in n - 1 downTo 0) {
      out[t] = state == 1
      if (switched[t][state]) state = 1 - state
    }
    return out
  }

  private fun smooth(x: FloatArray, sigma: Float = SMOOTHING): FloatArray {
    val r = ceil(3 * sigma).toInt() + 1
    val kernel = FloatArray(2 * r + 1) { exp(-0.5f * ((it - r) / sigma) * ((it - r) / sigma)) }
    val total = kernel.sum()
    return FloatArray(x.size) { t ->
      var sum = 0f
      for (k in kernel.indices) sum += kernel[k] * x[(t + k - r).coerceIn(0, x.size - 1)]
      sum / total
    }
  }
}
