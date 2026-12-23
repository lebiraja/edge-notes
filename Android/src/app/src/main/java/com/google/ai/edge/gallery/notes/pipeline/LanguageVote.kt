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

/**
 * Picks the Indian language of each piece. A speaker's pieces vote together, weighted by how
 * clearly each one is not English, so one unclear piece cannot switch the script.
 */
object LanguageVote {
  private const val OTHERS = 0.25f
  private const val CLEAR = 30f

  /** @param scores log-score per language index; empty when the piece is all English. */
  class Item(val speaker: Long?, val margin: Float, val scores: Map<Int, Float>)

  /** Average score per language for every speaker, helped a little by the whole recording. */
  fun speakers(items: List<Item>, languages: List<Int>): Map<Long?, Map<Int, Float>> =
    items
      .groupBy { it.speaker }
      .mapValues { (_, own) ->
        val weight = own.weight() + OTHERS * items.weight()
        languages.associateWith { l -> (own.sum(l) + OTHERS * items.sum(l)) / maxOf(weight, 1e-6f) }
      }

  /** A long, clearly non-English piece can overrule what the speaker usually speaks. */
  fun choose(speaker: Map<Int, Float>, item: Item, languages: List<Int>): Int {
    val own = ((item.margin - CLEAR) / CLEAR).coerceIn(0f, 1f) * 2
    return languages.maxBy { (speaker[it] ?: 0f) + own * (item.scores[it] ?: 0f) }
  }

  private fun List<Item>.weight() = map { it.margin }.sum()

  private fun List<Item>.sum(l: Int) = map { it.margin * (it.scores[l] ?: 0f) }.sum()
}
