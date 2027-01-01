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

/**
 * Notices work that ends the whole app, which no try-catch can. A mark is on disk while the work
 * runs, so finding it again means the app died in the middle.
 */
class CrashGuard(private val mark: File) {
  /** Call before starting [work]. False if the app died in exactly this work too often. */
  fun start(work: String): Boolean {
    val tries = 1 + (read()?.takeIf { it.first == work }?.second ?: 0)
    if (tries > MAX_TRIES) {
      finish()
      return false
    }
    mark.parentFile?.mkdirs()
    mark.outputStream().use {
      it.write("$tries $work".toByteArray())
      it.fd.sync()
    }
    return true
  }

  /** Call when the work ended in any way that left the app running. */
  fun finish() {
    mark.delete()
  }

  private fun read(): Pair<String, Int>? {
    val text = if (mark.exists()) mark.readText() else return null
    val tries = text.substringBefore(' ').toIntOrNull() ?: return null
    return text.substringAfter(' ') to tries
  }

  companion object {
    const val MAX_TRIES = 3
  }
}
