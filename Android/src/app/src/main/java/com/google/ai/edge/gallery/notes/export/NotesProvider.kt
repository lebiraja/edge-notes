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

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.google.ai.edge.gallery.notes.data.NoteKey
import com.google.ai.edge.gallery.notes.data.NotesRepository
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.key
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking

/**
 * Lets Remote It Up copy notes to the user's own laptop. Read only, and the diary does not exist
 * here. Unfinished notes are listed, so that a copy is not taken for deleted while its note is done
 * again, but cannot be read. The permission is checked in code as well, because the manifest does
 * not cover [call].
 */
class NotesProvider : ContentProvider() {
  @EntryPoint
  @InstallIn(SingletonComponent::class)
  interface Dependencies {
    fun repository(): NotesRepository
  }

  // Providers are created before the application is ready, so this waits for the first request.
  private val repository by lazy {
    EntryPointAccessors.fromApplication(app(), Dependencies::class.java).repository()
  }

  override fun onCreate() = true

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor {
    checkCaller()
    return when (val path = LaptopNotes.path(uri.pathSegments)) {
      is LaptopNotes.Path.All -> list()
      is LaptopNotes.Path.Note -> note(path.key)
      else -> throw IllegalArgumentException("Unknown path")
    }
  }

  private fun list(): Cursor = runBlocking {
    val dao = repository.dao
    val recordings = dao.getNotes()
    val segments = dao.getFinishedNotesSegments().groupBy { it.recordingId }
    val voices = voices()
    val withdrawn = repository.withdrawn.keys()
    MatrixCursor(arrayOf("key", "status", "revision", "audioBytes")).apply {
      for (recording in recordings) {
        if (!LaptopNotes.visible(recording, withdrawn)) continue
        val lines = LaptopNotes.lines(segments[recording.id].orEmpty(), voices)
        addRow(
          arrayOf<Any>(
            recording.key.toString(),
            LaptopNotes.status(recording.status),
            LaptopNotes.revision(recording, lines),
            audioBytes(recording),
          )
        )
      }
    }
  }

  private fun note(key: NoteKey): Cursor = runBlocking {
    val cursor =
      MatrixCursor(
        arrayOf(
          "key",
          "revision",
          "title",
          "createdAt",
          "durationMs",
          "status",
          "summary",
          "segments",
        )
      )
    find(key)?.let {
      val lines = LaptopNotes.lines(repository.dao.getSegments(it.id), voices())
      cursor.addRow(
        arrayOf<Any?>(
          key.toString(),
          LaptopNotes.revision(it, lines),
          it.title,
          it.createdAt,
          it.durationMs,
          LaptopNotes.status(it.status),
          it.summary,
          LaptopNotes.json(lines),
        )
      )
    }
    cursor
  }

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
    checkCaller()
    require(mode == "r") { "Read only" }
    val path = LaptopNotes.path(uri.pathSegments) as? LaptopNotes.Path.Audio
    val key = path?.key ?: throw FileNotFoundException("Unknown path")
    return runBlocking {
      val recording =
        find(key)?.takeIf { audioBytes(it) > 0 } ?: throw FileNotFoundException("Gone")
      val audio =
        ParcelFileDescriptor.open(repository.audio(recording), ParcelFileDescriptor.MODE_READ_ONLY)
      // Looked up again, because it may have been moved into the diary while it was being opened.
      if (find(key) == null) {
        audio.close()
        throw FileNotFoundException("Gone")
      }
      audio
    }
  }

  override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
    checkCaller()
    if (method != "withdrawn") return null
    val asked = extras?.getStringArray("keys").orEmpty().toList()
    val keys = runBlocking {
      LaptopNotes.withdrawn(asked, repository.withdrawn.keys(), repository.dao.getDiary())
    }
    return Bundle().apply { putStringArray("keys", keys.toTypedArray()) }
  }

  override fun getType(uri: Uri): String? {
    checkCaller()
    return when (LaptopNotes.path(uri.pathSegments)) {
      is LaptopNotes.Path.All -> "vnd.android.cursor.dir/vnd.edgenotes.note"
      is LaptopNotes.Path.Note -> "vnd.android.cursor.item/vnd.edgenotes.note"
      is LaptopNotes.Path.Audio -> "audio/wav"
      null -> null
    }
  }

  override fun insert(uri: Uri, values: ContentValues?): Uri? =
    throw UnsupportedOperationException()

  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?,
  ): Int = throw UnsupportedOperationException()

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
    throw UnsupportedOperationException()

  private suspend fun find(key: NoteKey): Recording? =
    repository.dao.getRecording(key.id)?.takeIf {
      it.key == key &&
        LaptopNotes.finished(it) &&
        LaptopNotes.visible(it, repository.withdrawn.keys())
    }

  private suspend fun voices() = repository.dao.getVoices().associate { it.id to it.label }

  /** 0 until the audio is complete: the length is only saved once it is. */
  private fun audioBytes(recording: Recording) =
    if (recording.durationMs > 0) repository.audio(recording).length() else 0L

  private fun checkCaller() =
    app().enforceCallingPermission("${app().packageName}.permission.READ_NOTES", null)

  private fun app(): Context = checkNotNull(context)

  companion object {
    fun notes(context: Context): Uri = Uri.parse("content://${context.packageName}.notes/notes")
  }
}
