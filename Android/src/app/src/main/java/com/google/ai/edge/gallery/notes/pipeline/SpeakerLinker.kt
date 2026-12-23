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

/** One speaker found inside one window of a recording. */
class LocalSpeaker(val embedding: FloatArray, val seconds: Float)

/** A speaker across a whole recording, built from the windows they were heard in. */
class SpeakerCluster(var embedding: FloatArray, var seconds: Float) {
  val members = mutableListOf<Int>()
}

/**
 * Decides who is who: joins speakers across windows, then matches them to remembered voices.
 * Pure logic with no Android or model dependencies.
 */
object SpeakerLinker {
  /** Same person inside one recording. Measured: 0.43 gives 0.5% false matches on clean speech. */
  const val SAME_IN_RECORDING = 0.50f
  /** Same person as a remembered voice. A wrong name is worse than a new "Speaker N". */
  const val SAME_AS_KNOWN = 0.50f
  /** Too little speech to be a new person; attach to the closest one if at least this similar. */
  const val FRAGMENT_ATTACH = 0.30f
  const val MIN_NEW_SPEAKER_SECONDS = 2.5f

  /** Returns the clusters; `members` hold indices into [locals]. Unattributable ones are left out. */
  fun cluster(locals: List<LocalSpeaker>): List<SpeakerCluster> {
    val clusters = mutableListOf<SpeakerCluster>()
    val fragments = mutableListOf<Int>()
    for (i in locals.indices.sortedByDescending { locals[it].seconds }) {
      val local = locals[i]
      val best = clusters.maxByOrNull { VoiceMath.similarity(it.embedding, local.embedding) }
      val score = best?.let { VoiceMath.similarity(it.embedding, local.embedding) } ?: -1f
      when {
        best != null && score >= SAME_IN_RECORDING -> {
          best.embedding =
            VoiceMath.blend(best.embedding, best.seconds, local.embedding, local.seconds)
          best.seconds += local.seconds
          best.members += i
        }
        local.seconds >= MIN_NEW_SPEAKER_SECONDS ->
          clusters += SpeakerCluster(local.embedding, local.seconds).apply { members += i }
        else -> fragments += i
      }
    }
    for (i in fragments) {
      val best =
        clusters.maxByOrNull { VoiceMath.similarity(it.embedding, locals[i].embedding) } ?: continue
      if (VoiceMath.similarity(best.embedding, locals[i].embedding) >= FRAGMENT_ATTACH) {
        best.members += i
      }
    }
    return clusters
  }

  /** Best-first one-to-one matching: two people in one recording never get the same known voice. */
  fun match(clusters: List<SpeakerCluster>, known: Map<Long, FloatArray>): Map<Int, Long> {
    val pairs =
      clusters.indices
        .flatMap { c ->
          known.map { (id, e) ->
            Triple(c, id, VoiceMath.similarity(clusters[c].embedding, e))
          }
        }
        .filter { it.third >= SAME_AS_KNOWN }
        .sortedByDescending { it.third }
    val result = mutableMapOf<Int, Long>()
    for ((c, id, _) in pairs) if (c !in result && id !in result.values) result[c] = id
    return result
  }
}
