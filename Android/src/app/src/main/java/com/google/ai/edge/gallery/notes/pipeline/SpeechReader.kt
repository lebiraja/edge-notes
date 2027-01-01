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

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** Runs one language's speech model. Only one of these should be open at a time. */
class SpeechReader(
  context: Context,
  language: SpeechLanguage,
  threads: Int = PhoneFit.speechThreads(context),
) : AutoCloseable {
  private val env = OrtEnvironment.getEnvironment()
  private val features = session(env, SpeechModels.bundled(context, "features.onnx"))
  private val model =
    try {
      session(env, SpeechModels.file(context, language), threads)
    } catch (e: Exception) {
      features.close()
      throw e
    }

  fun read(audio: FloatArray): Track {
    val padded = if (audio.size < MIN_SAMPLES) audio.copyOf(MIN_SAMPLES) else audio
    OnnxTensor.createTensor(env, FloatBuffer.wrap(padded), longArrayOf(1, padded.size.toLong())).use {
      input ->
      features.run(mapOf("audio" to input)).use { mel ->
        val signal = mel[0] as OnnxTensor
        OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(signal.info.shape[2])), longArrayOf(1))
          .use { length ->
            model.run(mapOf("audio_signal" to signal, "length" to length)).use {
              return best(it[0] as OnnxTensor)
            }
          }
      }
    }
  }

  private fun best(output: OnnxTensor): Track {
    val (_, frames, vocabulary) = output.info.shape.map { it.toInt() }
    val scores = output.floatBuffer
    val row = FloatArray(vocabulary)
    val ids = IntArray(frames)
    val confidence = FloatArray(frames)
    for (t in 0 until frames) {
      scores.get(row)
      var top = 0
      for (i in 1 until vocabulary) if (row[i] > row[top]) top = i
      ids[t] = top
      confidence[t] = row[top]
    }
    return Track(ids, confidence)
  }

  override fun close() {
    model.close()
    features.close()
  }

  companion object {
    private const val MIN_SAMPLES = 8000

    fun session(
      env: OrtEnvironment,
      file: File,
      threads: Int = PhoneFit.usualThreads,
    ): OrtSession =
      OrtSession.SessionOptions().use {
        it.setIntraOpNumThreads(threads)
        env.createSession(file.path, it)
      }

    /** Lines are "token id"; the last one is the blank. */
    fun tokens(context: Context, english: Boolean): List<String> =
      SpeechModels.bundled(context, if (english) "tokens_en.txt" else "tokens_indic.txt")
        .readLines()
        .filter { it.isNotEmpty() }
        .map { it.substringBeforeLast(' ') }
  }
}
