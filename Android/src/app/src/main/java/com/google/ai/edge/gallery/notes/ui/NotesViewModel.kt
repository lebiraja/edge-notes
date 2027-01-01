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

package com.google.ai.edge.gallery.notes.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.ai.edge.gallery.notes.DiaryReminder
import com.google.ai.edge.gallery.notes.NotesService
import com.google.ai.edge.gallery.notes.audio.AudioImport
import com.google.ai.edge.gallery.notes.audio.Wav
import com.google.ai.edge.gallery.notes.data.NotesRepository
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.RecordingStatus
import com.google.ai.edge.gallery.notes.data.Segment
import com.google.ai.edge.gallery.notes.data.Step
import com.google.ai.edge.gallery.notes.data.Story
import com.google.ai.edge.gallery.notes.data.Voice
import com.google.ai.edge.gallery.notes.export.NotesPdf
import com.google.ai.edge.gallery.notes.pipeline.SummaryModels
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class NotesViewModel
@Inject
constructor(
  @ApplicationContext private val context: Context,
  private val repository: NotesRepository,
) : ViewModel() {
  /** Null while loading. */
  val recordings: StateFlow<List<Recording>?> =
    repository.dao.recordings().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
  val diary: StateFlow<List<Recording>> =
    repository.dao.diary().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val stories: StateFlow<List<Story>> =
    repository.dao
      .stories()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val diaryAccess = DiaryAccess()
  val voices: StateFlow<List<Voice>> =
    repository.dao
      .voices()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val live = NotesService.live
  val message = MutableStateFlow<String?>(null)
  val importing = MutableStateFlow(false)

  init {
    // Force-stopping the app clears its alarms, so set the reminder again whenever it opens.
    DiaryReminder.schedule(context)
    run {
      repository.removeDiaryFromVoices()
      repository.deleteOrphanedCaches()
    }
  }

  fun recording(id: Long) = repository.dao.recording(id)

  fun segments(id: Long) = repository.dao.segments(id)

  fun audio(recording: Recording) = repository.audio(recording)

  fun voiceSample(id: Long) = repository.voiceSample(id)

  /** Resumes anything a crash, reboot or missing model left unfinished. */
  fun resumePending() {
    viewModelScope.launch {
      val cutOff =
        repository.dao.withStatus(RecordingStatus.RECORDING).any { it.id != live.value?.id }
      if (
        live.value == null &&
          (cutOff ||
            repository.dao.nextPending() != null ||
            (repository.weeksToWrite().isNotEmpty() && SummaryModels.selected(context) != null))
      ) {
        NotesService.process(context)
      }
    }
  }

  fun record(diary: Boolean = false) = NotesService.start(context, diary)

  fun stop() = NotesService.stop(context)

  fun rename(id: Long, title: String) = run { repository.dao.rename(id, title.trim()) }

  /** Moves between Notes and the diary, and writes the recording up again to suit. */
  fun move(recording: Recording, toDiary: Boolean) = run {
    repository.move(recording, toDiary)
    // Entries have no saved voices, so a recording leaving the diary starts by finding its speakers.
    val step = if (toDiary) Step.TRANSCRIBED else Step.NONE
    if (recording.step >= step) {
      repository.dao.setStep(recording.id, step)
      repository.dao.setStatus(recording.id, RecordingStatus.QUEUED)
      NotesService.process(context)
    }
  }

  fun delete(recording: Recording) = run { repository.delete(recording) }

  fun nameVoice(id: Long, name: String) = run { repository.nameVoice(id, name) }

  fun deleteVoice(id: Long) = run { repository.deleteVoice(id) }

  /** Writes the PDF to a file the user picked. */
  fun savePdf(uri: Uri, recording: Recording, segments: List<Segment>) =
    pdf {
      val names = repository.dao.getVoices().associateBy { it.id }
      val out = checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "no access" }
      out.use { NotesPdf().write(recording, segments, names, it) }
      message.value = "PDF saved"
    }

  fun sharePdf(recording: Recording, segments: List<Segment>, onReady: (Intent) -> Unit) =
    pdf {
      val names = repository.dao.getVoices().associateBy { it.id }
      val intent = NotesPdf.share(context, recording, segments, names)
      withContext(Dispatchers.Main) { onReady(intent) }
    }

  private fun pdf(block: suspend () -> Unit) {
    viewModelScope.launch(Dispatchers.IO) {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("NotesPdf", "Export failed", e)
        message.value = "Could not create the PDF: ${e.message}"
      }
    }
  }

  /** Runs the pipeline again from after [step]. The audio is never touched. */
  fun redo(id: Long, step: Int) = run {
    repository.dao.setStep(id, step)
    repository.dao.setStatus(id, RecordingStatus.QUEUED)
    NotesService.process(context)
  }

  /** Continues from the last finished step. */
  fun retry(recording: Recording) = redo(recording.id, recording.step.coerceAtMost(Step.TRANSCRIBED))

  fun import(uri: Uri) {
    if (importing.value) return
    importing.value = true
    viewModelScope.launch(Dispatchers.IO) {
      var recording: Recording? = null
      try {
        val name =
          context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        // Hidden from the queue until the audio is complete.
        recording = repository.newRecording(RecordingStatus.FAILED, name?.substringBeforeLast('.'))
        AudioImport.toWav(context, uri, repository.audio(recording))
        repository.dao.finishRecording(recording.id, Wav.durationMs(repository.audio(recording)))
        NotesService.process(context)
      } catch (e: Exception) {
        recording?.let { repository.delete(it) }
        message.value = "Could not import this file: ${e.message}"
      } finally {
        importing.value = false
      }
    }
  }

  private fun run(block: suspend () -> Unit) {
    viewModelScope.launch { block() }
  }
}
