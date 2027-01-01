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

import com.google.ai.edge.gallery.notes.data.Segment
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** Keeps finished model output on disk so an interrupted transcription resumes where it stopped. */
class TrackCache(private val dir: File, private val versions: Map<SpeechLanguage, String> = emptyMap()) {
  private val memory = mutableMapOf<String, Track>()

  // The times are part of the key: a segment id could be reused after "Transcribe again". So is the
  // model, which could be replaced before an interrupted recording continues.
  private fun key(s: Segment, l: SpeechLanguage) =
    "${s.id}_${s.startMs}_${s.endMs}_${l.code}_${versions[l].orEmpty()}"

  fun get(segment: Segment, language: SpeechLanguage): Track? {
    val key = key(segment, language)
    memory[key]?.let { return it }
    val file = File(dir, key)
    // A phone that switches off can leave a file cut short. It is then read again.
    if (!isWhole(file)) return null
    return DataInputStream(file.inputStream().buffered())
      .use { input ->
        val n = input.readInt()
        Track(IntArray(n) { input.readInt() }, FloatArray(n) { input.readFloat() })
      }
      .also { memory[key] = it }
  }

  private fun isWhole(file: File): Boolean {
    if (file.length() < Int.SIZE_BYTES) return false
    val n = DataInputStream(file.inputStream()).use { it.readInt() }
    return file.length() == Int.SIZE_BYTES + n * 8L
  }

  fun put(segment: Segment, language: SpeechLanguage, track: Track) {
    val key = key(segment, language)
    memory[key] = track
    dir.mkdirs()
    val tmp = File(dir, "$key.tmp")
    DataOutputStream(tmp.outputStream().buffered()).use { out ->
      out.writeInt(track.ids.size)
      track.ids.forEach(out::writeInt)
      track.confidence.forEach(out::writeFloat)
    }
    tmp.renameTo(File(dir, key))
  }

  fun clear() {
    memory.clear()
    dir.deleteRecursively()
  }
}
