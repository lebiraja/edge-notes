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

/**
 * Groups the voices heard in every window of a recording in one go. Windows are short and overlap
 * by half, so an hour stays small in memory and each second is analysed twice. Pure logic.
 */
object SpeakerBatch {
  const val WINDOW = 10 * Wav.RATE
  const val STEP = 5 * Wav.RATE
  /** The segmentation model's output: this many frames per window, this many samples each. */
  const val FRAMES = 589
  const val FRAME = 270
  /** Samples before the first frame. */
  const val FRAME_START = 360

  /** Voices are compared by cosine distance; this is where grouping stops. */
  private const val MAX_DISTANCE = 0.45f
  private const val MIN_GROUPING_SECONDS = 1.5f
  private const val MIN_SPEAKER_SECONDS = 4f

  /** One voice in one window. [active] marks the frames where it speaks. */
  class Voice(
    val window: Int,
    val active: BooleanArray,
    val embedding: FloatArray,
    val seconds: Float,
  )

  data class Turn(val start: Long, val end: Long, val speaker: Int)

  /** Returns the speaker of every voice, numbered from 0. */
  fun group(voices: List<Voice>): IntArray {
    if (voices.isEmpty()) return IntArray(0)
    val longest = voices.maxOf { it.seconds }
    val solid = voices.indices.filter { voices[it].seconds >= minOf(MIN_GROUPING_SECONDS, longest) }
    val groups = merge(solid.map { voices[it].embedding }).map { g -> g.map { solid[it] } }
    // Very small groups are noise or fragments, not another person.
    val totals = groups.map { g -> g.map { voices[it].seconds }.sum() }
    val real = groups.filterIndexed { i, _ -> totals[i] >= minOf(MIN_SPEAKER_SECONDS, totals.max()) }
    val labels = IntArray(voices.size) { -1 }
    real.forEachIndexed { label, group -> group.forEach { labels[it] = label } }
    val centers =
      real.map { g ->
        val sum = FloatArray(voices[0].embedding.size)
        for (i in g) for (d in sum.indices) sum[d] += voices[i].embedding[d] * voices[i].seconds
        VoiceMath.normalize(sum)
      }
    for (i in voices.indices) {
      if (labels[i] < 0) {
        labels[i] =
          centers.indices.maxBy { VoiceMath.similarity(centers[it], voices[i].embedding) }
      }
    }
    return labels
  }

  /** Average-linkage clustering that remembers nearest neighbours, so an hour takes well under a second. */
  private fun merge(points: List<FloatArray>): List<List<Int>> {
    val n = points.size
    val groups = Array<MutableList<Int>?>(n) { mutableListOf(it) }
    val distance =
      Array(n) { i -> FloatArray(n) { j -> 1 - VoiceMath.similarity(points[i], points[j]) } }
    val nearest = IntArray(n) { -1 }
    fun findNearest(i: Int) {
      nearest[i] = -1
      for (j in 0 until n) {
        if (j == i || groups[j] == null) continue
        if (nearest[i] < 0 || distance[i][j] < distance[i][nearest[i]]) nearest[i] = j
      }
    }
    for (i in 0 until n) findNearest(i)
    while (true) {
      val a =
        (0 until n)
          .filter { groups[it] != null && nearest[it] >= 0 }
          .minByOrNull { distance[it][nearest[it]] } ?: break
      val b = nearest[a]
      if (distance[a][b] > MAX_DISTANCE) break
      val sizeA = groups[a]!!.size
      val sizeB = groups[b]!!.size
      for (k in 0 until n) {
        if (k == a || k == b || groups[k] == null) continue
        val d = (distance[a][k] * sizeA + distance[b][k] * sizeB) / (sizeA + sizeB)
        distance[a][k] = d
        distance[k][a] = d
      }
      groups[a]!! += groups[b]!!
      groups[b] = null
      for (k in 0 until n) {
        if (groups[k] == null) continue
        if (k == a || nearest[k] == a || nearest[k] == b) findNearest(k)
        else if (distance[k][a] < distance[k][nearest[k]]) nearest[k] = a
      }
    }
    return groups.filterNotNull()
  }

  /**
   * Overlapping windows vote on who speaks in every frame. If they disagree, the window with that
   * moment nearer its middle wins, since it heard more around it. Positions are samples.
   */
  fun turns(voices: List<Voice>, labels: IntArray, windows: Int): List<Turn> {
    if (voices.isEmpty()) return emptyList()
    val frames = (windows - 1) * STEP / FRAME + FRAMES + 2
    val votes = Array(labels.max() + 1) { ByteArray(frames) }
    val trust = Array(votes.size) { ShortArray(frames) }
    val covered = ByteArray(frames)
    for (w in 0 until windows) for (f in 0 until FRAMES) covered[first(w) + f]++
    voices.forEachIndexed { i, voice ->
      val row = votes[labels[i]]
      val trusted = trust[labels[i]]
      for (f in 0 until FRAMES) {
        if (!voice.active[f]) continue
        val at = first(voice.window) + f
        row[at]++
        trusted[at] = (trusted[at] + minOf(f, FRAMES - 1 - f) + 1).toShort()
      }
    }
    val turns = mutableListOf<Turn>()
    var current = -1
    var from = 0
    for (f in 0..frames) {
      var speaker = -1
      if (f < frames) {
        speaker =
          votes.indices
            .filter { votes[it][f] > 0 && votes[it][f] * 2 >= covered[f] }
            .maxByOrNull { trust[it][f] } ?: -1
      }
      if (speaker != current) {
        if (current >= 0) turns += Turn(position(from), position(f), current)
        current = speaker
        from = f
      }
    }
    return turns
  }

  private fun first(window: Int) = ((window.toLong() * STEP + FRAME / 2) / FRAME).toInt()

  private fun position(frame: Int) = frame.toLong() * FRAME + FRAME_START
}
