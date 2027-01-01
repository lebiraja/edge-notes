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

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.gallery.common.getModelStorageDir
import com.google.ai.edge.gallery.notes.data.NotesRepository
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.Step
import com.google.ai.edge.gallery.notes.data.Story
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val TAG = "NotesSummary"

/** Step 3: summarize with a chat model the user downloaded in Edge Gallery's model manager. */
class SummaryStage(private val context: Context, private val repository: NotesRepository) {
  private val memory = PhoneFit.memory(context)

  /** Returns false if no usable chat model is on the phone. */
  suspend fun run(recording: Recording, onProgress: suspend (Float) -> Unit): Boolean {
    val dao = repository.dao
    val names = dao.getVoices().associate { it.id to it.label }
    val segments = dao.getSegments(recording.id).filter { SpeechBlend.hasWords(it.text) }
    val memo =
      SummaryPrompt.isMemo(recording.durationMs, segments.map { it.voiceId to it.endMs - it.startMs })
    val lines =
      segments.map { "${it.voiceId?.let(names::get) ?: "Unknown"}: ${it.text}" }
    if (lines.isEmpty()) {
      dao.setSummary(recording.id, SummaryPrompt.NO_SPEECH)
      dao.setStep(recording.id, Step.SUMMARIZED)
      return true
    }
    val model = SummaryModels.selected(context) ?: return false
    val engine = open(model)
    try {
      val chunks = SummaryPrompt.chunk(lines, memory.chunkTokens)
      val reply =
        if (recording.diaryDay != null) {
          // Written up in small parts, since an entry should keep nearly everything that was said.
          val parts = SummaryPrompt.chunk(segments.map { it.text.orEmpty() }, DIARY_CHUNK_TOKENS)
          SummaryPrompt.diaryReply(
            parts.mapIndexed { i, part ->
              onProgress(i / parts.size.toFloat())
              askInEnglish(engine, SummaryPrompt.diaryEntry(part), SummaryPrompt.DIARY_SYSTEM)
            }
          )
        } else if (memo) {
          val text = segments.joinToString("\n") { it.text.orEmpty() }
          val note = askInEnglish(engine, SummaryPrompt.memoNote(text), SummaryPrompt.MEMO_SYSTEM)
          onProgress(0.5f)
          val tasks = ask(engine, SummaryPrompt.memoTasks(text), system = SummaryPrompt.MEMO_SYSTEM)
          SummaryPrompt.memoReply(note, tasks)
        } else if (chunks.size == 1) {
          ask(engine, SummaryPrompt.whole(chunks[0]))
        } else {
          var notes =
            chunks.mapIndexed { i, chunk ->
              onProgress(i / (chunks.size + 1f))
              ask(engine, SummaryPrompt.part(chunk, i + 1, chunks.size), PART_TOKENS)
            }
          // Very long recordings: condense the notes until they fit in one prompt.
          while (SummaryPrompt.estimateTokens(notes.joinToString("\n")) > memory.chunkTokens) {
            val groups = SummaryPrompt.chunk(notes, memory.chunkTokens)
            if (groups.size >= notes.size) {
              notes = notes.map { it.take(memory.chunkTokens * 3 / notes.size) }
              break
            }
            notes = groups.mapIndexed { i, g -> ask(engine, SummaryPrompt.part(g, i + 1, groups.size), PART_TOKENS) }
          }
          ask(engine, SummaryPrompt.combine(notes))
        }
      val (title, body) = SummaryPrompt.parse(reply)
      check(body.isNotBlank()) { "The model returned an empty summary" }
      dao.setSummary(recording.id, body)
      title?.let { dao.setAiTitle(recording.id, it) }
      dao.setStep(recording.id, Step.SUMMARIZED)
      recording.diaryDay?.let { repository.dropStory(it) }
      return true
    } finally {
      engine.close()
    }
  }

  /** Writes the story of the week starting on [weekStart]. Returns false without a chat model. */
  suspend fun writeStory(weekStart: Long, entries: List<Recording>): Boolean {
    val model = SummaryModels.selected(context) ?: return false
    val limit = memory.chunkTokens * 3 / entries.size
    val days = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
    val texts =
      entries.map {
        LocalDate.ofEpochDay(checkNotNull(it.diaryDay)).format(days) to it.summary.orEmpty().take(limit)
      }
    val engine = open(model)
    try {
      val reply = ask(engine, SummaryPrompt.diaryWeek(texts), system = SummaryPrompt.DIARY_SYSTEM)
      val (title, text) = SummaryPrompt.parse(reply)
      check(text.isNotBlank()) { "The model returned an empty story" }
      repository.dao.save(Story(weekStart, title ?: "Your week", text))
      return true
    } finally {
      engine.close()
    }
  }

  private fun open(model: File): Engine {
    // Models that can draft several words ahead write noticeably faster on the GPU.
    val canDraft =
      runCatching {
          ModelInfo.from(model.path).use { it is ModelInfo.Llm && it.hasSpeculativeDecodingSupport() }
        }
        .getOrDefault(false)
    val attempts =
      listOfNotNull(
        (Backend.GPU() to true).takeIf { canDraft },
        Backend.GPU() to false,
        Backend.CPU() to false,
      )
    attempts.forEachIndexed { i, (backend, draft) ->
      try {
        return start(model, backend, draft).also {
          Log.i(TAG, "Using ${backend.name}, drafting ahead: $draft")
        }
      } catch (e: Exception) {
        if (i == attempts.lastIndex) throw e
        Log.w(TAG, "${backend.name} (drafting ahead: $draft) failed, trying the next option", e)
      }
    }
    error("No way to run the model")
  }

  @OptIn(ExperimentalApi::class)
  private fun start(model: File, backend: Backend, draft: Boolean): Engine {
    val config = EngineConfig(modelPath = model.path, backend = backend, maxNumTokens = memory.promptTokens)
    val engine = Engine(config)
    ExperimentalFlags.enableSpeculativeDecoding = draft
    try {
      engine.initialize()
      return engine
    } catch (e: Exception) {
      runCatching { engine.close() }
      throw e
    } finally {
      ExperimentalFlags.enableSpeculativeDecoding = false
    }
  }

  private fun askInEnglish(engine: Engine, prompt: String, system: String): String {
    val reply = ask(engine, prompt, system = system)
    if (SummaryPrompt.isEnglish(reply)) return reply
    return ask(engine, SummaryPrompt.translate(reply), system = system)
  }

  private fun ask(
    engine: Engine,
    prompt: String,
    limit: Int = MAX_OUTPUT_TOKENS,
    system: String = SummaryPrompt.SYSTEM,
  ): String {
    val started = SystemClock.elapsedRealtime()
    val reply =
      engine
        .createConversation(
          ConversationConfig(
            systemInstruction = Contents.of(system),
            samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.3),
          )
        )
        .use { it.sendMessage(prompt, maxOutputToken = limit).toString().trim() }
    val ms = SystemClock.elapsedRealtime() - started
    Log.i(TAG, "Read ${prompt.length} and wrote ${reply.length} characters in $ms ms")
    return reply
  }

  private companion object {
    const val MAX_OUTPUT_TOKENS = 1200
    /** Notes on one part of a long recording. */
    const val PART_TOKENS = 500
    const val DIARY_CHUNK_TOKENS = 1500
  }
}

/** Chat models already downloaded through Edge Gallery that can write summaries. */
object SummaryModels {
  private const val PREFS = "notes"
  private const val KEY = "summary_model"
  private val NOT_CHAT =
    listOf("embedding", "functiongemma", "garden", "mobile", "tts", "phonon", "kokoro", "asr", "parakeet")

  fun available(context: Context): List<File> {
    val tight = PhoneFit.memoryGb(context) < PhoneFit.ROOMY_GB
    return getModelStorageDir(context)
      .walkTopDown()
      .maxDepth(4)
      .filter { it.extension == "litertlm" && it.length() > 400_000_000 }
      .filter { f -> NOT_CHAT.none { f.path.lowercase().contains(it) } }
      // With little memory, the smallest one is the most likely to finish.
      .sortedBy { if (tight) it.length() else rank(it.path.lowercase()).toLong() }
      .toList()
  }

  fun selected(context: Context): File? {
    val files = available(context)
    val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
    return files.find { it.name == saved } ?: files.firstOrNull()
  }

  fun select(context: Context, file: File) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, file.name).apply()
  }

  private fun rank(path: String) =
    when {
      "gemma-4-e2b" in path || "gemma_4_e2b" in path -> 0
      "gemma-4" in path || "gemma_4" in path -> 1
      "gemma-3n" in path || "gemma_3n" in path -> 2
      else -> 3
    }
}
