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
import android.content.Context
import com.google.ai.edge.gallery.notes.audio.Wav
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.nio.FloatBuffer

/** Finds the voices in a batch of windows, and turns each into a voice fingerprint. */
class VoiceReader(context: Context) : AutoCloseable {
  private val env = OrtEnvironment.getEnvironment()
  private val segmentation =
    SpeechReader.session(env, SpeechModels.bundled(context, "segmentation.onnx"))
  private val extractor = extractor(context, "speaker_fast.onnx")

  /** [audio] starts at window [first] and holds [count] windows; missing samples are silence. */
  fun read(audio: FloatArray, first: Int, count: Int): List<SpeakerBatch.Voice> {
    val input = FloatBuffer.allocate(count * SpeakerBatch.WINDOW)
    for (w in 0 until count) {
      val from = (w * SpeakerBatch.STEP).coerceAtMost(audio.size)
      val size = minOf(SpeakerBatch.WINDOW, audio.size - from)
      input.position(w * SpeakerBatch.WINDOW)
      input.put(audio, from, size)
    }
    input.rewind()
    val shape = longArrayOf(count.toLong(), 1, SpeakerBatch.WINDOW.toLong())
    val classes =
      OnnxTensor.createTensor(env, input, shape).use { x ->
        segmentation.run(mapOf("x" to x)).use { result ->
          val scores = (result[0] as OnnxTensor).floatBuffer
          IntArray(count * SpeakerBatch.FRAMES) { f ->
            SPEAKERS.indices.maxBy { scores.get(f * SPEAKERS.size + it) }
          }
        }
      }
    return (0 until count).flatMap { w ->
      val heard = IntArray(SpeakerBatch.FRAMES) { SPEAKERS[classes[w * SpeakerBatch.FRAMES + it]] }
      (0 until 3).mapNotNull { k -> voice(audio, first, w, heard, 1 shl k) }
    }
  }

  private fun voice(
    audio: FloatArray,
    first: Int,
    w: Int,
    heard: IntArray,
    bit: Int,
  ): SpeakerBatch.Voice? {
    val active = BooleanArray(heard.size) { heard[it] and bit != 0 }
    // People talking over each other blur the fingerprint, so prefer the moments they are alone.
    val alone = BooleanArray(heard.size) { heard[it] == bit }
    val used = if (alone.count { it } * SpeakerBatch.FRAME >= Wav.RATE / 2) alone else active
    val speech = FloatArray(used.count { it } * SpeakerBatch.FRAME)
    if (speech.size < MIN_SAMPLES) return null
    var n = 0
    for (f in used.indices) {
      if (!used[f]) continue
      val from = w * SpeakerBatch.STEP + SpeakerBatch.FRAME_START + f * SpeakerBatch.FRAME
      val size = minOf(SpeakerBatch.FRAME, audio.size - from)
      if (size <= 0) break
      audio.copyInto(speech, n, from, from + size)
      n += size
    }
    if (n < MIN_SAMPLES) return null
    val embedding = fingerprint(extractor, listOf(speech.copyOf(n))) ?: return null
    return SpeakerBatch.Voice(first + w, active, embedding, n / Wav.RATE.toFloat())
  }

  override fun close() {
    segmentation.close()
    extractor.release()
  }

  companion object {
    private const val THREADS = 4
    private const val MIN_SAMPLES = Wav.RATE * 3 / 10
    /** The model names a class per combination of up to 2 of 3 speakers. These are the bits. */
    private val SPEAKERS = intArrayOf(0, 1, 2, 4, 3, 5, 6)

    fun extractor(context: Context, model: String) =
      SpeakerEmbeddingExtractor(
        config =
          SpeakerEmbeddingExtractorConfig(
            model = SpeechModels.bundled(context, model).path,
            numThreads = THREADS,
          )
      )

    fun fingerprint(extractor: SpeakerEmbeddingExtractor, speech: List<FloatArray>): FloatArray? {
      val stream = extractor.createStream()
      try {
        speech.forEach { stream.acceptWaveform(it, Wav.RATE) }
        stream.inputFinished()
        return if (extractor.isReady(stream)) VoiceMath.normalize(extractor.compute(stream)) else null
      } finally {
        stream.release()
      }
    }
  }
}
