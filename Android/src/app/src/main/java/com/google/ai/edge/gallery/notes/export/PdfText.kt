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

package com.google.ai.edge.gallery.notes.export

import com.google.ai.edge.gallery.notes.data.Segment

/** Prepares notes for the PDF. Pure logic. */
object PdfText {
  enum class Kind {
    HEADING,
    PARAGRAPH,
    BULLET,
  }

  data class Block(val kind: Kind, val text: String, val level: Int = 0, val marker: String? = null)

  data class Run(val text: String, val bold: Boolean)

  data class Turn(val voiceId: Long?, val startMs: Long, val endMs: Long, val text: String)

  private const val MAX_GAP_MS = 5_000
  private const val MAX_TURN_MS = 60_000
  private val BULLET = Regex("""^(\s*)([-*•]|\d+[.)])\s+(.*)$""")

  /** The small part of markdown that summaries use. */
  fun blocks(markdown: String): List<Block> =
    markdown.lines().mapNotNull { line ->
      val trimmed = line.trim()
      val bullet = BULLET.find(line)
      when {
        trimmed.isEmpty() || trimmed.all { it == '-' } -> null
        trimmed.startsWith("#") ->
          Block(Kind.HEADING, trimmed.trimStart('#').replace("**", "").trim())
        bullet != null -> {
          val (space, mark, text) = bullet.destructured
          val level = (space.replace("\t", "    ").length / 2).coerceAtMost(3)
          Block(Kind.BULLET, text, level, if (mark[0].isDigit()) mark else "•")
        }
        else -> Block(Kind.PARAGRAPH, trimmed)
      }
    }

  fun runs(text: String): List<Run> =
    text
      .split("**")
      .mapIndexed { i, part -> Run(part, bold = i % 2 == 1) }
      .filter { it.text.isNotEmpty() }

  /** Joins what one person says in a row into paragraphs of up to about a minute. */
  fun turns(segments: List<Segment>): List<Turn> {
    val turns = mutableListOf<Turn>()
    for (s in segments.sortedBy { it.startMs }) {
      val text = s.text?.trim().orEmpty()
      if (text.isEmpty()) continue
      val last = turns.lastOrNull()
      if (
        last != null &&
          last.voiceId == s.voiceId &&
          s.startMs - last.endMs <= MAX_GAP_MS &&
          s.endMs - last.startMs <= MAX_TURN_MS
      ) {
        turns[turns.lastIndex] = last.copy(endMs = s.endMs, text = "${last.text} $text")
      } else {
        turns += Turn(s.voiceId, s.startMs, s.endMs, text)
      }
    }
    return turns
  }

  fun duration(ms: Long): String {
    val s = (ms + 500) / 1000
    return when {
      s >= 3600 -> "${s / 3600} h ${s / 60 % 60} min"
      s >= 60 -> "${s / 60} min ${s % 60} s"
      else -> "$s s"
    }
  }

  /** A name every file system and app accepts. */
  fun fileName(title: String) =
    title.replace(Regex("""[\\/:*?"<>|\p{Cntrl}\s]+"""), " ").trim().trim('.').take(80).trim().ifEmpty { "Notes" } +
      ".pdf"
}
