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

  /** For a note someone records for themselves. */
  const val MEMO_SYSTEM =
    "You turn a spoken memo into a clean written note in English. The transcript comes from speech " +
      "recognition and may be in Tamil, Malayalam, Telugu, Kannada, Hindi, English or a mix. English " +
      "words are often spelled in Indian scripts, and some words are misheard. Use only what was said."

  // Two small questions: asked for everything at once, a phone-sized model drops tasks.
  private const val MEMO_NOTE =
    "Rewrite this memo in the first person, the way its speaker would have typed it, in short " +
      "paragraphs. Drop filler words and repeats. Keep every name, number, date, time and place. " +
      "People correct themselves while talking: the last version they say is the right one, so write " +
      "only that and never mention the earlier one. Do not add anything that was not said.\n" +
      "Example memo: um it costs fifty no sixty dollars and we meet in hall one sorry hall two\n" +
      "Example reply:\nTITLE: Cost and meeting place\nIt costs sixty dollars. We meet in hall two.\n" +
      "Start with TITLE: and a specific title of at most 7 words. Write only the note."

  private const val MEMO_TASKS =
    "List everything the speaker of this memo needs to do or buy. Write one line starting with - for " +
      "each, in English, with its deadline if stated. Include the ones without a deadline. If the " +
      "speaker corrects themselves, use only the last version. If there is nothing to do, reply NONE. " +
      "Ideas, wishes, opinions and facts are not tasks. Use only words like need to, have to, must, " +
      "should, buy, call or remember as a sign of a task.\n" +
      "Example memo: I have to tell Priya by Monday no Tuesday and book the hall the food was great\n" +
      "Example reply:\n- Tell Priya by Tuesday\n- Book the hall\n" +
      "Example memo: I visited the new shop the coffee is ninety rupees what if we met there every week\n" +
      "Example reply:\nNONE"

  const val NO_SPEECH = "No speech was found in this recording."

  const val DIARY_SYSTEM =
    "You turn someone's spoken diary into written English. The transcript comes from speech " +
      "recognition and may be in Tamil, Malayalam, Telugu, Kannada, Hindi, English or a mix. English " +
      "words are often spelled in Indian scripts, and some words are misheard. Use only what was said."

  private const val DIARY_ENTRY =
    "Write this as a diary entry in English, in the first person, in simple words and short " +
      "paragraphs. Drop filler words and repeats. Keep every event, name, number, place and feeling " +
      "they mention. People correct themselves while talking: the last version they say is the right " +
      "one, so write only that and never mention the earlier one. Do not add feelings, lessons, " +
      "advice or a closing line that they did not say.\n" +
      "Example transcript: um we met at the park no the beach and Ravi paid fifty no sixty rupees\n" +
      "Example reply:\nTITLE: Meeting at the beach\nWe met at the beach. Ravi paid sixty rupees.\n" +
      "Start with TITLE: and a specific title of at most 7 words. Write only the entry, all in English."

  private const val DIARY_WEEK =
    "Below are someone's diary entries from one week. Write the story of their week in the first " +
      "person and past tense, in 100 to 150 words, as 2 or 3 flowing paragraphs. Do not go day by " +
      "day and do not use day headings. Tell the main thread of the week from start to finish, " +
      "joining things that belong together even if they happened on different days, then mention the " +
      "rest briefly. Leave out small details like prices. Use only what the entries say: no invented " +
      "events, feelings, lessons or advice.\n" +
      "Start with TITLE: and a specific title of at most 7 words. Write only the story."

  fun translate(text: String) =
    "Translate this into simple English. Keep the TITLE: line, the paragraphs, and every name and " +
      "number. Write only the translation.\n\n$text"

  /** False if a good part of [text] is in an Indian script: small models sometimes copy the input. */
  fun isEnglish(text: String): Boolean {
    val letters = text.count { it.isLetter() }
    return text.count { it.isLetter() && it in INDIAN_SCRIPTS } <= letters * MAX_OTHER_SCRIPT
  }

  /** Devanagari to Malayalam. */
  private val INDIAN_SCRIPTS = '\u0900'..'\u0D7F'
  /** Leaves room for a quoted word or name. */
  private const val MAX_OTHER_SCRIPT = 0.1

  fun diaryEntry(transcript: String) = "$DIARY_ENTRY\n\nTranscript:\n$transcript"

  /** @param entries the day's name and its text, in order. */
  fun diaryWeek(entries: List<Pair<String, String>>) =
    "$DIARY_WEEK\n\n" + entries.joinToString("\n\n") { (day, text) -> "$day:\n$text" }

  /** Joins the written-up parts of one entry under the first part's title. */
  fun diaryReply(parts: List<String>): String {
    val parsed = parts.map(::parse)
    val title = parsed.firstNotNullOfOrNull { it.first }
    val body = parsed.map { it.second }.filter { it.isNotBlank() }.joinToString("\n\n")
    return if (title == null) body else "TITLE: $title\n$body"
  }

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

  fun memoNote(transcript: String) = "$MEMO_NOTE\n\nMemo:\n$transcript"

  fun memoTasks(transcript: String) = "$MEMO_TASKS\n\nMemo:\n$transcript"

  /** Joins the two memo replies, keeping only real list lines from [tasks]. */
  fun memoReply(note: String, tasks: String): String {
    val list =
      tasks
        .lines()
        .map { it.trim() }
        .filter { it.startsWith("- ") || it.startsWith("* ") }
        .map { "- " + it.drop(2).trim() }
        .filter { it.length > 2 && !it.drop(2).trim('.', ' ').equals("none", ignoreCase = true) }
        .distinct()
    if (list.isEmpty()) return note.trim()
    return note.trim() + "\n\n## To do\n" + list.joinToString("\n")
  }

  /**
   * True for a short recording where one person does nearly all the talking. A little speech from
   * someone else is allowed, since a cough or a passer-by can be heard as another voice.
   *
   * @param speech each piece's voice and length. A null voice was too short to recognise.
   */
  fun isMemo(durationMs: Long, speech: List<Pair<Long?, Long>>): Boolean {
    if (durationMs > MEMO_MAX_MS) return false
    val byVoice = speech.filter { it.first != null }.groupBy({ it.first }, { it.second })
    val total = byVoice.values.sumOf { it.sum() }
    return total > 0 && byVoice.values.maxOf { it.sum() } >= total * MEMO_MAIN_VOICE
  }

  private const val MEMO_MAX_MS = 5 * 60_000L
  private const val MEMO_MAIN_VOICE = 0.9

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
