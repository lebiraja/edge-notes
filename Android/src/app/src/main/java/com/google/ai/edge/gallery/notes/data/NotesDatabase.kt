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

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Where a recording is in the pipeline. Stored by name: add values, never rename them. */
enum class RecordingStatus {
  RECORDING,
  QUEUED,
  SPEAKERS,
  TRANSCRIBING,
  SUMMARIZING,
  DONE,
  /** Transcribed, but there is no summary model on the phone yet. */
  NEEDS_SUMMARY_MODEL,
  /** No speech model is downloaded, so nothing could be transcribed. */
  NEEDS_SPEECH_MODEL,
  FAILED,
}

/** The last finished step, so interrupted work resumes instead of starting over. */
object Step {
  const val NONE = 0
  const val SPEAKERS = 1
  const val TRANSCRIBED = 2
  const val SUMMARIZED = 3
}

@Entity(tableName = "recordings")
data class Recording(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val title: String,
  val createdAt: Long,
  /** File name inside the recordings folder. */
  val audioFile: String,
  val durationMs: Long = 0,
  val status: RecordingStatus = RecordingStatus.RECORDING,
  val step: Int = Step.NONE,
  val progress: Float = 0f,
  val error: String? = null,
  val summary: String? = null,
  /** True once the user names the recording, so the AI title doesn't replace it. */
  val titleEdited: Boolean = false,
)

@Entity(tableName = "segments", indices = [Index("recordingId"), Index("voiceId")])
data class Segment(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val recordingId: Long,
  val startMs: Long,
  val endMs: Long,
  /** The matched [Voice], or null for speech too short to attribute. */
  val voiceId: Long?,
  val language: String? = null,
  /** Null until transcribed. */
  val text: String? = null,
)

/** A voice remembered across all recordings. [name] is null until the user labels it. */
@Entity(tableName = "voices")
data class Voice(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val name: String? = null,
  val embedding: ByteArray,
  /** Seconds of speech behind [embedding]; weights later updates. */
  val seconds: Float,
  val createdAt: Long,
) {
  val label: String
    get() = name ?: "Speaker $id"

  override fun equals(other: Any?) =
    other is Voice &&
      id == other.id &&
      name == other.name &&
      seconds == other.seconds &&
      embedding.contentEquals(other.embedding)

  override fun hashCode() = id.hashCode()
}

@Dao
interface NotesDao {
  @Query("SELECT * FROM recordings ORDER BY createdAt DESC") fun recordings(): Flow<List<Recording>>

  @Query("SELECT * FROM recordings WHERE id = :id") fun recording(id: Long): Flow<Recording?>

  @Query("SELECT * FROM recordings WHERE id = :id") suspend fun getRecording(id: Long): Recording?

  @Query("SELECT * FROM recordings WHERE status = :status ORDER BY createdAt")
  suspend fun withStatus(status: RecordingStatus): List<Recording>

  @Query(
    "SELECT * FROM recordings WHERE status IN ('QUEUED','SPEAKERS','TRANSCRIBING','SUMMARIZING') ORDER BY createdAt LIMIT 1"
  )
  suspend fun nextPending(): Recording?

  @Insert suspend fun insert(recording: Recording): Long

  @Query("UPDATE recordings SET durationMs = :ms, status = 'QUEUED' WHERE id = :id")
  suspend fun finishRecording(id: Long, ms: Long)

  @Query(
    "UPDATE recordings SET status = :status, progress = :progress, error = :error WHERE id = :id"
  )
  suspend fun setStatus(
    id: Long,
    status: RecordingStatus,
    progress: Float = 0f,
    error: String? = null,
  )

  @Query("UPDATE recordings SET step = :step WHERE id = :id") suspend fun setStep(id: Long, step: Int)

  @Query("UPDATE recordings SET title = :title, titleEdited = 1 WHERE id = :id")
  suspend fun rename(id: Long, title: String)

  @Query("UPDATE recordings SET title = :title WHERE id = :id AND titleEdited = 0")
  suspend fun setAiTitle(id: Long, title: String)

  @Query("UPDATE recordings SET summary = :summary WHERE id = :id")
  suspend fun setSummary(id: Long, summary: String)

  @Query("DELETE FROM recordings WHERE id = :id") suspend fun deleteRecordingRow(id: Long)

  @Query("SELECT * FROM segments WHERE recordingId = :id ORDER BY startMs")
  fun segments(id: Long): Flow<List<Segment>>

  @Query("SELECT * FROM segments WHERE recordingId = :id ORDER BY startMs")
  suspend fun getSegments(id: Long): List<Segment>

  @Insert suspend fun insertSegments(segments: List<Segment>)

  @Query("UPDATE segments SET language = :language WHERE id = :id")
  suspend fun setLanguage(id: Long, language: String)

  @Query("UPDATE segments SET text = :text WHERE id = :id")
  suspend fun setText(id: Long, text: String)

  @Query("DELETE FROM segments WHERE recordingId = :id") suspend fun deleteSegments(id: Long)

  @Query("SELECT * FROM voices ORDER BY name IS NULL, name COLLATE NOCASE, id")
  fun voices(): Flow<List<Voice>>

  @Query("SELECT * FROM voices") suspend fun getVoices(): List<Voice>

  @Insert suspend fun insert(voice: Voice): Long

  @Update suspend fun update(voice: Voice)

  @Query("UPDATE voices SET name = :name WHERE id = :id")
  suspend fun renameVoice(id: Long, name: String?)

  @Query("DELETE FROM voices WHERE id = :id") suspend fun deleteVoiceRow(id: Long)

  @Query("UPDATE segments SET voiceId = :to WHERE voiceId = :from")
  suspend fun moveSegments(from: Long, to: Long?)

  @Transaction
  suspend fun saveSpeakers(id: Long, segments: List<Segment>) {
    deleteSegments(id)
    insertSegments(segments)
    setStep(id, Step.SPEAKERS)
  }

  @Transaction
  suspend fun deleteRecording(id: Long) {
    deleteSegments(id)
    deleteRecordingRow(id)
  }

  @Transaction
  suspend fun mergeVoices(from: Long, merged: Voice) {
    moveSegments(from, merged.id)
    update(merged)
    deleteVoiceRow(from)
  }

  @Transaction
  suspend fun deleteVoice(id: Long) {
    moveSegments(id, null)
    deleteVoiceRow(id)
  }
}

/**
 * Bump [Database.version] for every schema change and add a Migration. Never use a destructive
 * fallback here: it would erase the user's recordings on an app update.
 */
@Database(entities = [Recording::class, Segment::class, Voice::class], version = 1)
abstract class NotesDatabase : RoomDatabase() {
  abstract fun dao(): NotesDao
}
