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

package com.google.ai.edge.gallery.notes

import com.google.ai.edge.gallery.notes.data.NoteKey
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.RecordingStatus
import com.google.ai.edge.gallery.notes.data.Segment
import com.google.ai.edge.gallery.notes.data.Withdrawn
import com.google.ai.edge.gallery.notes.data.key
import com.google.ai.edge.gallery.notes.export.LaptopNotes
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LaptopNotesTest {
  @get:Rule val folder = TemporaryFolder()

  private val note =
    Recording(
      id = 7,
      title = "Plans",
      createdAt = 1_000,
      audioFile = "1000.wav",
      durationMs = 5_000,
      status = RecordingStatus.DONE,
      summary = "We made plans.",
    )
  private val key = "7-1000"
  private val segments =
    listOf(
      Segment(id = 2, recordingId = 7, startMs = 900, endMs = 1_500, voiceId = null, text = "Yes"),
      Segment(1, recordingId = 7, startMs = 0, endMs = 800, voiceId = 3, "en", "Shall we?"),
      Segment(id = 3, recordingId = 7, startMs = 2_000, endMs = 2_100, voiceId = 3, text = null),
    )

  private lateinit var file: File
  private lateinit var withdrawn: Withdrawn

  /** Stands in for the recordings table. */
  private val rows = mutableMapOf<Long, Recording>()

  @Before
  fun setUp() {
    file = File(folder.root, "withdrawn")
    withdrawn = Withdrawn(file)
    rows[note.id] = note
  }

  private fun move(toDiary: Boolean) = runBlocking {
    withdrawn.move(note.key, toDiary) {
      rows[note.id] = rows.getValue(note.id).copy(diaryDay = if (toDiary) 20_000 else null)
    }
  }

  private fun listed() = rows.values.filter { LaptopNotes.visible(it, withdrawn.keys()) }

  private fun withdrawn(vararg asked: String) =
    LaptopNotes.withdrawn(
      asked.toList(),
      withdrawn.keys(),
      rows.values.filter { it.diaryDay != null },
    )

  private fun revision(recording: Recording = note, name: String = "Speaker 3") =
    LaptopNotes.revision(recording, LaptopNotes.lines(segments, mapOf(3L to name)))

  @Test
  fun revisionFollowsWhatTheNoteSaysAndNotProgress() {
    assertEquals(revision(), revision(note.copy(progress = 0.5f, step = 2, error = "x")))
    assertNotEquals(revision(), revision(name = "Asha"))
    assertNotEquals(revision(), revision(note.copy(title = "Other")))
    assertNotEquals(revision(), revision(note.copy(summary = null)))
    assertNotEquals(revision(), revision(note.copy(durationMs = 6_000)))
    assertNotEquals(revision(), revision(note.copy(status = RecordingStatus.FAILED)))
    // Both are "working" to the laptop.
    assertEquals(
      revision(note.copy(status = RecordingStatus.QUEUED)),
      revision(note.copy(status = RecordingStatus.SUMMARIZING)),
    )
  }

  @Test
  fun onlyFinishedNotesAreCopied() {
    val finished = RecordingStatus.entries.filter { LaptopNotes.finished(note.copy(status = it)) }
    assertEquals(listOf(RecordingStatus.DONE), finished)
  }

  @Test
  fun linesAreInOrderWithNamesAndWithoutEmptyOnes() {
    assertEquals(
      """[{"start":0,"end":800,"speaker":"Asha","language":"en","text":"Shall we?"},""" +
        """{"start":900,"end":1500,"speaker":null,"language":null,"text":"Yes"}]""",
      LaptopNotes.json(LaptopNotes.lines(segments, mapOf(3L to "Asha"))),
    )
  }

  @Test
  fun everyStatusHasItsWord() {
    val words = RecordingStatus.entries.groupBy(LaptopNotes::status)
    assertEquals(listOf(RecordingStatus.DONE), words["done"])
    assertEquals(listOf(RecordingStatus.NEEDS_SUMMARY_MODEL), words["no_summary"])
    assertEquals(listOf(RecordingStatus.NEEDS_SPEECH_MODEL), words["no_text"])
    assertEquals(listOf(RecordingStatus.FAILED), words["failed"])
    assertEquals(5, words["working"]?.size)
  }

  @Test
  fun diaryAndUnfinishedRecordingsAreNeverVisible() {
    assertTrue(LaptopNotes.visible(note, emptySet()))
    for (status in RecordingStatus.entries) {
      assertFalse(LaptopNotes.visible(note.copy(status = status, diaryDay = 20_000), emptySet()))
    }
    assertFalse(LaptopNotes.visible(note.copy(status = RecordingStatus.RECORDING), emptySet()))
  }

  @Test
  fun movedThenDeletedStaysWithdrawn() {
    move(toDiary = true)
    assertTrue(listed().isEmpty())
    assertEquals(listOf(key), withdrawn(key))
    rows.clear()
    assertEquals(listOf(key), withdrawn(key))
    // Also after the app was restarted.
    withdrawn = Withdrawn(file)
    assertEquals(listOf(key), withdrawn(key))
  }

  @Test
  fun movedBackIsAvailableAgain() {
    move(toDiary = true)
    move(toDiary = false)
    assertEquals(listOf(note), listed())
    assertTrue(withdrawn(key).isEmpty())
  }

  @Test
  fun keyIsSavedBeforeTheRowChanges() {
    assertThrows(IOException::class.java) {
      runBlocking { withdrawn.move(note.key, toDiary = true) { throw IOException() } }
    }
    assertEquals(setOf(key), withdrawn.keys())
    assertTrue(listed().isEmpty())
    // Leaving the diary is the other way round, so a failure there keeps the key.
    assertThrows(IOException::class.java) {
      runBlocking { withdrawn.move(note.key, toDiary = false) { throw IOException() } }
    }
    assertEquals(setOf(key), withdrawn.keys())
  }

  @Test
  fun entryMadeInTheDiaryIsAnsweredOnlyByItsKey() {
    rows[8] = note.copy(id = 8, createdAt = 2_000, diaryDay = 20_000)
    assertTrue(withdrawn().isEmpty())
    assertTrue(withdrawn(key, "9-2000").isEmpty())
    // Same id from before a reinstall: a different recording.
    assertTrue(withdrawn("8-1999").isEmpty())
    assertEquals(listOf("8-2000"), withdrawn(key, "8-2000"))
  }

  @Test
  fun malformedKeysAreRefused() {
    assertEquals(NoteKey(7, 1_000), NoteKey.parse(key))
    val bad =
      listOf(
        "", "-", "7", "7-", "-1000", "7-1000-1", "07-1000", "+7-1000", "7-+1000", "7--1000",
        "0-1000", "-7-1000", " 7-1000", "7-1000\n", "7-1000/..", "../7-1000", "7-1000.wav",
        "௭-1000", "99999999999999999999-1", "7-1000' OR 1=1",
      )
    for (text in bad) assertNull(text, NoteKey.parse(text))
  }

  @Test
  fun onlyKnownPathsAreAnswered() {
    assertEquals(LaptopNotes.Path.All, LaptopNotes.path(listOf("notes")))
    assertEquals(LaptopNotes.Path.Note(note.key), LaptopNotes.path(listOf("notes", key)))
    assertEquals(LaptopNotes.Path.Audio(note.key), LaptopNotes.path(listOf("notes", key, "audio")))
    val bad =
      listOf(
        listOf(),
        listOf("diary"),
        listOf("stories", key),
        listOf("notes", "../notes.db"),
        listOf("notes", "1000.wav", "audio"),
        listOf("notes", key, "video"),
        listOf("notes", key, "audio", ".."),
      )
    for (parts in bad) assertNull(parts.toString(), LaptopNotes.path(parts))
  }
}
