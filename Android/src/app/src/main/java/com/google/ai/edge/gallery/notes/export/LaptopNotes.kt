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

import com.google.ai.edge.gallery.notes.data.NoteKey
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.RecordingStatus
import com.google.ai.edge.gallery.notes.data.Segment
import com.google.ai.edge.gallery.notes.data.key
import com.google.gson.GsonBuilder
import java.security.MessageDigest

/** What a laptop may see of the notes, and in which words. Pure logic. */
object LaptopNotes {
  /** Field names are the ones the laptop reads. */
  data class Line(
    val start: Long,
    val end: Long,
    val speaker: String?,
    val language: String?,
    val text: String,
  )

  sealed interface Path {
    data object All : Path

    data class Note(val key: NoteKey) : Path

    data class Audio(val key: NoteKey) : Path
  }

  private val gson = GsonBuilder().serializeNulls().disableHtmlEscaping().create()

  /** Null for anything that is not exactly one of the three known paths. */
  fun path(parts: List<String>): Path? {
    if (parts.firstOrNull() != "notes") return null
    if (parts.size == 1) return Path.All
    val key = NoteKey.parse(parts[1]) ?: return null
    return when {
      parts.size == 2 -> Path.Note(key)
      parts.size == 3 && parts[2] == "audio" -> Path.Audio(key)
      else -> null
    }
  }

  /** The one rule for lists, notes and audio: the diary and unfinished recordings do not exist. */
  fun visible(recording: Recording, withdrawn: Set<String>) =
    recording.diaryDay == null &&
      recording.status != RecordingStatus.RECORDING &&
      recording.key.toString() !in withdrawn

  /** Only a finished note is copied: transcript, speakers and summary are all there. */
  fun finished(recording: Recording) = recording.status == RecordingStatus.DONE

  /** The [asked] keys that are in the diary now, or were moved there and then deleted. */
  fun withdrawn(asked: List<String>, moved: Set<String>, diary: List<Recording>): List<String> {
    val gone = moved + diary.map { it.key.toString() }
    return asked.filter { it in gone }
  }

  fun status(status: RecordingStatus) =
    when (status) {
      RecordingStatus.RECORDING,
      RecordingStatus.QUEUED,
      RecordingStatus.SPEAKERS,
      RecordingStatus.TRANSCRIBING,
      RecordingStatus.SUMMARIZING -> "working"
      RecordingStatus.DONE -> "done"
      RecordingStatus.NEEDS_SUMMARY_MODEL -> "no_summary"
      RecordingStatus.NEEDS_SPEECH_MODEL -> "no_text"
      RecordingStatus.FAILED -> "failed"
    }

  /** [voices] are the labels the app shows, by voice id. */
  fun lines(segments: List<Segment>, voices: Map<Long, String>): List<Line> =
    segments
      .sortedWith(compareBy({ it.startMs }, { it.id }))
      .mapNotNull { s ->
        val text = s.text?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        Line(s.startMs, s.endMs, voices[s.voiceId], s.language, text)
      }

  fun json(lines: List<Line>): String = gson.toJson(lines)

  /** Changes when a copy would be out of date. Progress is left out, or it would change all day. */
  fun revision(recording: Recording, lines: List<Line>): String {
    val content =
      listOf(
        recording.title,
        status(recording.status),
        recording.durationMs,
        recording.summary,
        lines,
      )
    return MessageDigest.getInstance("SHA-256")
      .digest(gson.toJson(content).toByteArray())
      .joinToString("") { "%02x".format(it) }
  }
}
