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

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.gallery.notes.NotesService
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil

private const val TAG = "NotesPhoneFit"

/**
 * Fits the work to the phone. Threads are measured, because the number of cores says little about
 * how fast they are together. Memory use follows from how much the phone has.
 */
object PhoneFit {
  /**
   * @property windows speaker windows analysed together
   * @property promptTokens what the chat model can hold, question and answer together
   * @property chunkTokens transcript given to the chat model at once
   */
  data class Memory(val windows: Int, val promptTokens: Int, val chunkTokens: Int)

  private val ROOMY = Memory(windows = 8, promptTokens = 8192, chunkTokens = 6000)
  private val TIGHT = Memory(windows = 4, promptTokens = 4096, chunkTokens = 2400)
  /** What Gemma 4 E2B asks for. */
  const val ROOMY_GB = 8

  fun memory(gb: Int) = if (gb >= ROOMY_GB) ROOMY else TIGHT

  fun memory(context: Context) = memory(memoryGb(context))

  fun memoryGb(context: Context): Int {
    val info = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
    return gigabytes(info.totalMem)
  }

  /** The size on the box. Android reports a little less, as the system keeps some for itself. */
  fun gigabytes(totalBytes: Long) = ceil(totalBytes / (1024.0 * 1024 * 1024)).toInt()

  val cores
    get() = Runtime.getRuntime().availableProcessors()

  /** Used by the small models, and by the speech models until they are measured. */
  val usualThreads
    get() = cores.coerceIn(1, 4)

  /** Not lowered when the phone is hot: 2 threads were a third slower than 4 on a hot phone. */
  fun speechThreads(context: Context) = measuredThreads(context) ?: usualThreads

  /** Null until measured on this version of the phone's system. */
  fun measuredThreads(context: Context): Int? {
    val prefs = prefs(context)
    if (prefs.getString(KEY_SYSTEM, null) != Build.FINGERPRINT) return null
    return prefs.getInt(KEY_THREADS, 0).takeIf { it > 0 }
  }

  /**
   * Times the speech model on [audio] and remembers the best number of threads. Does nothing once
   * measured. It is skipped, and tried again next time, if the phone is hot or starts recording.
   */
  suspend fun measure(
    context: Context,
    speech: SpeechModels.Model,
    audio: FloatArray,
    checkpoint: suspend () -> Unit,
  ) {
    if (measuredThreads(context) != null) return
    val heat = context.getSystemService(PowerManager::class.java).currentThermalStatus
    if (heat >= PowerManager.THERMAL_STATUS_SEVERE) return
    var disturbed = false
    try {
      val best =
        fastest(options(cores)) { threads ->
          checkpoint()
          SpeechReader(context, speech, threads).use { reader ->
            reader.read(audio) // The first run also sets things up.
            val nanos = (1..RUNS).minOf { time { reader.read(audio) } }
            if (NotesService.live.value != null) disturbed = true
            Log.i(TAG, "$threads threads: ${nanos / 1_000_000} ms")
            nanos
          }
        }
      if (disturbed) return
      Log.i(TAG, "Using $best threads")
      prefs(context)
        .edit()
        .putInt(KEY_THREADS, best)
        .putString(KEY_SYSTEM, Build.FINGERPRINT)
        .apply()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Could not measure, keeping $usualThreads threads", e)
    }
  }

  fun options(cores: Int) = listOf(2, 4, 6, 8).filter { it <= cores }.ifEmpty { listOf(1) }

  /** Adds threads for as long as it clearly helps: more than that only makes heat. */
  suspend fun fastest(options: List<Int>, time: suspend (Int) -> Long): Int {
    var best = options.first()
    var bestTime = time(best)
    for (threads in options.drop(1)) {
      val now = time(threads)
      if (now > bestTime * WORTH_IT) break
      best = threads
      bestTime = now
    }
    return best
  }

  private inline fun time(block: () -> Unit): Long {
    val start = SystemClock.elapsedRealtimeNanos()
    block()
    return SystemClock.elapsedRealtimeNanos() - start
  }

  private fun prefs(context: Context) = context.getSharedPreferences("notes", Context.MODE_PRIVATE)

  /** Measuring takes some seconds, so short recordings are not held up by it. */
  const val WORTH_MEASURING_MS = 5 * 60_000L
  private const val WORTH_IT = 0.92
  private const val RUNS = 2
  private const val KEY_THREADS = "speech_threads"
  private const val KEY_SYSTEM = "speech_threads_system"
}
