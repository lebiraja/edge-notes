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

import java.io.File
import java.io.FileOutputStream

/** Names a note outside the app. Ids start again after a reinstall, so the time is part of it. */
data class NoteKey(val id: Long, val createdAt: Long) {
  override fun toString() = "$id-$createdAt"

  companion object {
    /** Null unless [text] is exactly what [toString] writes. */
    fun parse(text: String): NoteKey? {
      val id = text.substringBefore('-').toLongOrNull() ?: return null
      val createdAt = text.substringAfter('-').toLongOrNull() ?: return null
      return NoteKey(id, createdAt).takeIf { id > 0 && createdAt >= 0 && it.toString() == text }
    }
  }
}

val Recording.key
  get() = NoteKey(id, createdAt)

/**
 * Keys of notes that were moved into the diary, so a laptop that copied one can be told to drop it.
 * Kept in a file and not in the database, because a key has to outlive its recording.
 */
class Withdrawn(private val file: File) {
  @Synchronized
  fun keys(): Set<String> = if (file.exists()) file.readLines().toSet() else emptySet()

  /**
   * Runs [change], which moves the recording. The key is saved before it goes into the diary and
   * dropped after it has left, so a crash in between hides a note but never shows an entry.
   */
  suspend fun move(key: NoteKey, toDiary: Boolean, change: suspend () -> Unit) {
    if (toDiary) update { it + key.toString() }
    change()
    if (!toDiary) update { it - key.toString() }
  }

  @Synchronized
  private fun update(edit: (Set<String>) -> Set<String>) {
    val next = File("${file.path}.new")
    FileOutputStream(next).use {
      it.write(edit(keys()).joinToString("\n").toByteArray())
      it.fd.sync()
    }
    check(next.renameTo(file)) { "Could not save the withdrawn notes" }
  }
}
