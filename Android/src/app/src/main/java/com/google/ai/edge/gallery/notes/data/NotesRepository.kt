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

package com.google.ai.edge.gallery.notes.data

import android.content.Context
import androidx.room.Room
import com.google.ai.edge.gallery.notes.audio.Wav
import com.google.ai.edge.gallery.notes.pipeline.SummaryPrompt
import com.google.ai.edge.gallery.notes.pipeline.VoiceMath
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Owns the notes database and audio files. All of it is internal storage, kept across updates. */
@Singleton
class NotesRepository @Inject constructor(@ApplicationContext private val context: Context) {
  val dao: NotesDao =
    Room.databaseBuilder(context, NotesDatabase::class.java, "notes.db")
      .addMigrations(NotesDatabase.MIGRATION_1_2)
      .build()
      .dao()

  private val recordingsDir = File(context.filesDir, "recordings").apply { mkdirs() }
  private val voicesDir = File(context.filesDir, "voices").apply { mkdirs() }

  fun audio(recording: Recording) = File(recordingsDir, recording.audioFile)

  fun freeBytes() = recordingsDir.usableSpace

  fun voiceSample(voiceId: Long) = File(voicesDir, "$voiceId.wav")

  suspend fun newRecording(
    status: RecordingStatus,
    title: String? = null,
    diary: Boolean = false,
  ): Recording {
    val now = System.currentTimeMillis()
    val recording =
      Recording(
        title =
          title ?: SimpleDateFormat("EEE d MMM, h:mm a", Locale.getDefault()).format(Date(now)),
        createdAt = now,
        audioFile = "$now.wav",
        status = status,
        diaryDay = if (diary) Diary.dayOf(now).toEpochDay() else null,
      )
    return recording.copy(id = dao.insert(recording))
  }

  /** Queues recordings that were cut off when the app or phone died; their audio is on disk. */
  suspend fun recoverInterrupted(createdBefore: Long = Long.MAX_VALUE) {
    for (recording in dao.withStatus(RecordingStatus.RECORDING)) {
      if (recording.createdAt >= createdBefore) continue
      val file = audio(recording)
      val ms = Wav.durationMs(file)
      if (ms < MIN_RECORDING_MS) {
        delete(recording)
      } else {
        Wav.repairHeader(file)
        dao.finishRecording(recording.id, ms)
      }
    }
  }

  /** Moves a recording into the diary, on the day it was made, or back to Notes. */
  suspend fun move(recording: Recording, toDiary: Boolean) {
    val day = Diary.dayOf(recording.createdAt).toEpochDay()
    dao.setDiaryDay(recording.id, if (toDiary) day else null)
    dropStory(recording.diaryDay ?: day)
  }

  /** Removes the story of a day's week because its entries changed. It is written again later. */
  suspend fun dropStory(diaryDay: Long) =
    dao.deleteStory(Diary.weekStart(LocalDate.ofEpochDay(diaryDay)).toEpochDay())

  /** Diary entries that have been written up, by the start of their week, for weeks with no story. */
  suspend fun weeksToWrite(): Map<Long, List<Recording>> {
    val entries =
      dao.getDiary().filter { it.step == Step.SUMMARIZED && it.summary != SummaryPrompt.NO_SPEECH }
    val weeks =
      Diary.weeksToWrite(
        entries.mapNotNull { it.diaryDay },
        dao.writtenWeeks().toSet(),
        Diary.today(),
      )
    return weeks.associateWith { week -> entries.filter { it.diaryDay in week..week + 6 } }
  }

  suspend fun delete(recording: Recording) {
    dao.deleteRecording(recording.id)
    recording.diaryDay?.let { dropStory(it) }
    audio(recording).delete()
  }

  /** Names a voice. Giving it the name of another voice merges the two. */
  suspend fun nameVoice(id: Long, name: String) {
    val trimmed = name.trim()
    val voices = dao.getVoices()
    val voice = voices.find { it.id == id } ?: return
    val same =
      voices.find { it.id != id && trimmed.isNotEmpty() && it.name.equals(trimmed, true) }
    if (same == null) {
      dao.renameVoice(id, trimmed.ifEmpty { null })
      return
    }
    val embedding =
      VoiceMath.blend(
        VoiceMath.fromBytes(same.embedding),
        same.seconds,
        VoiceMath.fromBytes(voice.embedding),
        voice.seconds,
      )
    dao.mergeVoices(
      from = id,
      merged =
        same.copy(
          embedding = VoiceMath.toBytes(embedding),
          seconds = same.seconds + voice.seconds,
        ),
    )
    voiceSample(id).delete()
  }

  suspend fun deleteVoice(id: Long) {
    dao.deleteVoice(id)
    voiceSample(id).delete()
  }

  companion object {
    const val MIN_RECORDING_MS = 1000L
  }
}
