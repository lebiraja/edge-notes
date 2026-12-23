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

/** Prompt text and transcript splitting for summaries. Pure logic. */
object SummaryPrompt {
  const val SYSTEM =
    "You write accurate meeting notes in English. The transcript comes from speech recognition and " +
      "may be in Tamil, Malayalam, Telugu, Kannada, Hindi, English or a mix. English words are often " +
      "spelled in Indian scripts, and some words are misheard. Use only what the transcript says. " +
      "If something is unclear, say so instead of guessing. Keep speaker names exactly as given."

  private const val FORMAT =
    "Reply in English using exactly this layout, and leave out a section that has nothing in it:\n" +
      "TITLE: a specific title of at most 7 words\n" +
      "## Overview\n2 to 4 sentences.\n" +
      "## Key points\n- at most 10 short bullets, the most important first\n" +
      "## Decisions\n- only what was agreed; put requests that are not approved yet under Key points\n" +
      "## Action items\n- **Name**: one line for every task, with its deadline if stated. The name is the person who " +
      "will do it, not the one who asked. List each task once, under one name\n" +
      "Write only the notes, with no comments about how you made them."

  fun whole(transcript: String) = "$FORMAT\n\nTranscript:\n$transcript"

  fun part(transcript: String, index: Int, count: Int) =
    "This is part $index of $count of a transcript. In English, write at most 12 bullets of one short " +
      "sentence each, for someone who will write the final meeting notes. Start a bullet with " +
      "DECISION: if something was agreed, with TASK: and the name of the person who will do it " +
      "if someone was given or promised to do something, and with FACT: for anything else that matters. Always keep names, numbers and " +
      "dates. Skip small talk and repeated points.\n\nTranscript:\n$transcript"

  fun combine(notes: List<String>) =
    "$FORMAT\n\nBelow are notes from consecutive parts of one meeting. Write the notes for the whole " +
      "meeting. Merge points that repeat, and if a later part changes something, keep only the " +
      "latest version. Do not mention the parts.\n\n" +
      notes.mapIndexed { i, n -> "Part ${i + 1}:\n$n" }.joinToString("\n\n")

  /** Slightly high for Gemma in every supported language: going over the limit fails the summary. */
  fun estimateTokens(text: String): Int = (text.sumOf { (if (it.code < 128) 25 else 45).toInt() } / 100) + 1

  /** Groups lines into chunks of at most [maxTokens]; a single longer line gets its own chunk. */
  fun chunk(lines: List<String>, maxTokens: Int): List<String> {
    val chunks = mutableListOf<String>()
    val current = StringBuilder()
    var tokens = 0
    for (line in lines) {
      val cost = estimateTokens(line)
      if (current.isNotEmpty() && tokens + cost > maxTokens) {
        chunks += current.toString()
        current.clear()
        tokens = 0
      }
      if (current.isNotEmpty()) current.append('\n')
      current.append(line)
      tokens += cost
    }
    if (current.isNotEmpty()) chunks += current.toString()
    return chunks
  }

  /** Splits a reply into its title, if it gave one, and the markdown body. */
  fun parse(reply: String): Pair<String?, String> {
    val lines = reply.trim().lines()
    val index = lines.indexOfFirst { it.trim().trimStart('*', '#', ' ').startsWith("TITLE:", true) }
    if (index !in 0..2) return null to reply.trim()
    val title = lines[index].substringAfter(':').trim().trim('*', '"', ' ').take(80)
    return title.ifEmpty { null } to lines.drop(index + 1).joinToString("\n").trim()
  }
}
