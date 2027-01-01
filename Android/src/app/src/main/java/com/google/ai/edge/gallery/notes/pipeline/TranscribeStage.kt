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
import com.google.ai.edge.gallery.notes.audio.Wav
import com.google.ai.edge.gallery.notes.data.NotesRepository
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.Segment
import com.google.ai.edge.gallery.notes.data.Step
import java.io.File
import java.nio.FloatBuffer

/**
 * Step 2: transcribe. English and the speaker's Indian language are both read, one model in memory
 * at a time, then blended so each word appears in the script it belongs to.
 */
class TranscribeStage(private val context: Context, private val repository: NotesRepository) {
  /** Runs [checkpoint] between segments; it may suspend to yield to a live recording. */
  suspend fun run(
    recording: Recording,
    languages: List<SpeechLanguage>,
    checkpoint: suspend (Float) -> Unit,
  ) {
    val segments = repository.dao.getSegments(recording.id)
    val cache = TrackCache(File(context.cacheDir, "speech/${recording.id}"))
    val indic = languages.filter { it != SpeechLanguage.ENGLISH }
    val hasEnglish = SpeechLanguage.ENGLISH in languages
    var share = 0f

    suspend fun read(language: SpeechLanguage, pieces: List<Segment>, end: Float) {
      val start = share
      val missing = pieces.filter { cache.get(it, language) == null }
      if (missing.isNotEmpty()) {
        if (recording.durationMs >= PhoneFit.WORTH_MEASURING_MS) {
          val longest = missing.maxBy { it.endMs - it.startMs }
          PhoneFit.measure(context, language, audio(recording, longest)) { checkpoint(start) }
        }
        SpeechReader(context, language).use { reader ->
          missing.forEachIndexed { i, piece ->
            val track = reader.read(audio(recording, piece))
            cache.put(
              piece,
              language,
              if (language == SpeechLanguage.ENGLISH) SpeechBlend.alignEnglish(track) else track,
            )
            checkpoint(start + (end - start) * (i + 1) / missing.size)
          }
        }
      }
      share = end
    }

    fun english(piece: Segment) = cache.get(piece, SpeechLanguage.ENGLISH)

    if (hasEnglish) read(SpeechLanguage.ENGLISH, segments, if (indic.isEmpty()) 1f else 0.2f)
    // Pure English needs no other model.
    val mixed =
      if (indic.isEmpty()) emptyList()
      else segments.filter { s -> english(s)?.let(SpeechBlend::clearlyEnglish) != true }

    val chosen = mutableMapOf<Long, SpeechLanguage>()
    if (indic.size == 1) {
      read(indic[0], mixed, 1f)
      mixed.forEach { chosen[it.id] = indic[0] }
    } else if (mixed.isNotEmpty()) {
      // Each speaker's longest pieces are read in every language to learn what they speak.
      val samples = mixed.groupBy { it.voiceId }.values.flatMap(::longest)
      indic.forEachIndexed { i, l -> read(l, samples, 0.2f + 0.5f * (i + 1) / indic.size) }
      val all = indic.map { it.ordinal }
      val env = OrtEnvironment.getEnvironment()
      SpeechReader.session(env, SpeechModels.bundled(context, "lid.onnx")).use { detector ->
        suspend fun evidence(piece: Segment, among: List<SpeechLanguage>): LanguageVote.Item {
          checkpoint(share)
          val tracks = among.associateWith { cache.get(piece, it)!! }
          val part =
            english(piece)?.let { SpeechBlend.nonEnglish(tracks.values, it) }
              ?: SpeechBlend.NonEnglish(
                tracks.values.first().ids.indices.toList(),
                tracks.values.first().ids.size.toFloat(),
              )
          if (part.frames.isEmpty()) return LanguageVote.Item(piece.voiceId, 0f, emptyMap())
          val heard = score(env, detector, pick(audio(recording, piece), part.frames))
          val scores =
            tracks.entries.associate { (l, t) ->
              val frames = part.frames.filter { it < t.confidence.size }
              val fit = frames.map { t.confidence[it] }.average().toFloat()
              l.ordinal to heard[l.ordinal].coerceAtLeast(-8f) + FIT_WEIGHT * fit
            }
          return LanguageVote.Item(piece.voiceId, part.margin, scores)
        }

        val votes = samples.map { evidence(it, indic) }
        val speakers = LanguageVote.speakers(votes, all)
        samples.forEachIndexed { i, piece ->
          val best = LanguageVote.choose(speakers.getValue(piece.voiceId), votes[i], all)
          chosen[piece.id] = SpeechLanguage.entries[best]
        }
        // The rest is read only in languages that speaker was heard using.
        val rest = mixed.filter { it.id !in chosen }
        val used =
          samples.groupBy { it.voiceId }.mapValues { (_, own) -> own.map { chosen.getValue(it.id) }.distinct() }
        val needed = rest.flatMap { used.getValue(it.voiceId) }.distinct()
        needed.forEachIndexed { i, l ->
          read(l, rest.filter { l in used.getValue(it.voiceId) }, 0.7f + 0.3f * (i + 1) / needed.size)
        }
        for (piece in rest) {
          val among = used.getValue(piece.voiceId)
          chosen[piece.id] =
            if (among.size == 1) {
              among[0]
            } else {
              val speaker = speakers.getValue(piece.voiceId)
              SpeechLanguage.entries[
                  LanguageVote.choose(speaker, evidence(piece, among), among.map { it.ordinal })]
            }
        }
      }
    }

    val indicTokens = SpeechReader.tokens(context, english = false)
    val englishTokens = SpeechReader.tokens(context, english = true)
    for (piece in segments) {
      val language = chosen[piece.id]
      val en = english(piece)
      val local = language?.let { cache.get(piece, it) }
      val result =
        when {
          local == null -> SpeechBlend.Result(SpeechBlend.plain(en!!, englishTokens), false)
          en == null -> SpeechBlend.Result(SpeechBlend.plain(local, indicTokens), true)
          else -> SpeechBlend.blend(local, indicTokens, en, englishTokens)
        }
      val written = if (result.hasIndic && language != null) language else SpeechLanguage.ENGLISH
      repository.dao.setLanguage(piece.id, written.code)
      repository.dao.setText(piece.id, result.text)
    }
    repository.dao.setStep(recording.id, Step.TRANSCRIBED)
    cache.clear()
  }

  private fun longest(pieces: List<Segment>): List<Segment> {
    var total = 0L
    return pieces
      .sortedByDescending { it.endMs - it.startMs }
      .takeWhile { piece -> (total < SAMPLE_MS).also { total += piece.endMs - piece.startMs } }
  }

  /** The audio of the given 40 ms frames, joined, up to what the detector needs. */
  private fun pick(audio: FloatArray, frames: List<Int>): FloatArray {
    val limit = LID_SECONDS * Wav.RATE
    val out = FloatArray(minOf(frames.size * FRAME, limit))
    var n = 0
    for (f in frames) {
      val from = f * FRAME
      val count = minOf(FRAME, audio.size - from, out.size - n)
      if (count <= 0) break
      audio.copyInto(out, n, from, from + count)
      n += count
    }
    if (n == 0) return FloatArray(Wav.RATE)
    // The detector needs at least a second, so very short speech is repeated.
    return FloatArray(maxOf(n, Wav.RATE)) { out[it % n] }
  }

  private fun score(env: OrtEnvironment, session: OrtSession, audio: FloatArray): FloatArray =
    OnnxTensor.createTensor(env, FloatBuffer.wrap(audio), longArrayOf(1, audio.size.toLong())).use {
      input ->
      session.run(mapOf("audio" to input)).use { result ->
        @Suppress("UNCHECKED_CAST") (result[0].value as Array<FloatArray>)[0]
      }
    }

  private fun audio(recording: Recording, segment: Segment): FloatArray =
    Wav.read(
      repository.audio(recording),
      segment.startMs * Wav.RATE / 1000,
      ((segment.endMs - segment.startMs) * Wav.RATE / 1000).toInt(),
    )

  private companion object {
    const val FRAME = 640
    const val LID_SECONDS = 8
    const val SAMPLE_MS = 60_000L
    const val FIT_WEIGHT = 15f
  }
}
