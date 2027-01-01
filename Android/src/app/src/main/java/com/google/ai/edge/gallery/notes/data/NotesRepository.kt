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
import com.google.ai.edge.gallery.notes.export.LaptopNotes
import com.google.ai.edge.gallery.notes.export.NotesProvider
import com.google.ai.edge.gallery.notes.pipeline.SpeakerLinker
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns the notes database and audio files. All of it is internal storage, kept across updates. */
@Singleton
class NotesRepository @Inject constructor(@ApplicationContext private val context: Context) {
  val dao: NotesDao =
    Room.databaseBuilder(context, NotesDatabase::class.java, "notes.db")
      .addMigrations(NotesDatabase.MIGRATION_1_2)
      .build()
      .dao()

  val withdrawn = Withdrawn(File(context.filesDir, "withdrawn"))

  private val recordingsDir = File(context.filesDir, "recordings").apply { mkdirs() }
  private val voicesDir = File(context.filesDir, "voices").apply { mkdirs() }

  init {
    // Tells Remote It Up that there is something new to copy, without it having to ask again.
    // Progress on an unfinished note is not: that would wake it every few seconds.
    CoroutineScope(Dispatchers.IO).launch {
      val notes =
        dao.recordings().map { all -> all.map { it.key to it.takeIf(LaptopNotes::finished) } }
      val voices = dao.voices().map { all -> all.map { it.id to it.label } }
      combine(notes.distinctUntilChanged(), voices.distinctUntilChanged(), ::Pair)
        .drop(1)
        .conflate()
        .collect {
          context.contentResolver.notifyChange(NotesProvider.notes(context), null)
          delay(MIN_NOTIFY_GAP_MS)
        }
    }
  }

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

  /**
   * Moves a recording into the diary, on the day it was made, or back to Notes. Closing the screen
   * must not stop it halfway.
   */
  suspend fun move(recording: Recording, toDiary: Boolean) =
    withContext(NonCancellable + Dispatchers.IO) {
      val day = Diary.dayOf(recording.createdAt).toEpochDay()
      withdrawn.move(recording.key, toDiary) {
        dao.setDiaryDay(recording.id, if (toDiary) day else null)
      }
      dropStory(recording.diaryDay ?: day)
      if (toDiary) removeDiaryFromVoices()
    }

  /**
   * The diary is locked and Voices is not, so nothing from an entry may be heard or listed there.
   * New entries never save a voice; this clears up after recordings moved into the diary, and after
   * the first diary version, which did save them. Unlinking comes last, so a crash only repeats it.
   */
  suspend fun removeDiaryFromVoices() = withContext(Dispatchers.IO) {
    val voices = dao.getVoices().associateBy { it.id }
    for ((id, since) in dao.diaryVoices()) {
      val sample = voiceSample(id)
      // A clip saved before the first entry was recorded cannot be from the diary.
      if (sample.exists() && sample.lastModified() < since) continue
      sample.delete()
      val spoken = dao.longestInNotes(id)
      val source = spoken?.let { dao.getRecording(it.recordingId) }
      if (source != null) {
        val start = spoken.startMs * Wav.RATE / 1000
        saveSample(id, source, start, (spoken.endMs - spoken.startMs) * Wav.RATE / 1000)
      } else if (voices[id]?.name == null) {
        dao.deleteVoice(id)
      }
    }
    dao.unlinkDiaryVoices()
  }

  /** Saves a short clip of a voice. Positions are in samples. */
  fun saveSample(voiceId: Long, recording: Recording, start: Long, length: Long) {
    val count = minOf(length, SAMPLE_SECONDS * Wav.RATE.toLong()).toInt()
    Wav.write(voiceSample(voiceId), Wav.read(audio(recording), start, count))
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
    speechCache(recording.id).deleteRecursively()
  }

  /** What the speech models heard so far. Private like the recording, and deleted with it. */
  fun speechCache(id: Long) = File(speechCaches, id.toString())

  private val speechCaches = File(context.cacheDir, "speech")

  /** Removes what earlier versions of the app left behind when a recording was deleted. */
  suspend fun deleteOrphanedCaches() =
    withContext(Dispatchers.IO) { orphans(speechCaches) { dao.getRecording(it) != null } }
      .forEach { it.deleteRecursively() }

  /** Names a voice. Giving it the name of another voice merges the two. */
  suspend fun nameVoice(id: Long, name: String) {
    val trimmed = name.trim()
    val voices = dao.getVoices()
    val voice = voices.find { it.id == id } ?: return
    val same =
      voices.find { it.id != id && trimmed.isNotEmpty() && it.name.equals(trimmed, true) }
    if (same == null) dao.renameVoice(id, trimmed.ifEmpty { null }) else merge(voice, same)
    mergeDuplicateVoices()
  }

  /** Joins unnamed voices to the named person they surely are, so nobody has to be named twice. */
  suspend fun mergeDuplicateVoices() {
    val (named, unnamed) = dao.getVoices().partition { it.name != null }
    fun prints(voices: List<Voice>) =
      voices.associate { it.id to VoiceMath.fromBytes(it.embedding) }
    for ((from, into) in SpeakerLinker.duplicates(prints(named), prints(unnamed))) {
      // Read again, since each merge changes the named voice.
      val current = dao.getVoices().associateBy { it.id }
      merge(current[from] ?: continue, current[into] ?: continue)
    }
  }

  private suspend fun merge(voice: Voice, into: Voice) {
    val embedding =
      VoiceMath.blend(
        VoiceMath.fromBytes(into.embedding),
        into.seconds,
        VoiceMath.fromBytes(voice.embedding),
        voice.seconds,
      )
    dao.mergeVoices(
      from = voice.id,
      merged =
        into.copy(
          embedding = VoiceMath.toBytes(embedding),
          seconds = into.seconds + voice.seconds,
        ),
    )
    voiceSample(voice.id).delete()
  }

  suspend fun deleteVoice(id: Long) {
    dao.deleteVoice(id)
    voiceSample(id).delete()
  }

  companion object {
    const val MIN_RECORDING_MS = 1000L
    private const val SAMPLE_SECONDS = 8
    private const val MIN_NOTIFY_GAP_MS = 2000L
  }
}

/** The folders in [caches] whose recording no longer exists. */
internal suspend fun orphans(caches: File, exists: suspend (Long) -> Boolean): List<File> =
  caches.listFiles().orEmpty().filter { dir -> dir.name.toLongOrNull()?.let { exists(it) } != true }
