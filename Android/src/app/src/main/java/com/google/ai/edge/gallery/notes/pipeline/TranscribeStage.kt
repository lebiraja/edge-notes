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
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.gallery.notes.audio.Wav
import com.google.ai.edge.gallery.notes.data.NotesRepository
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.Segment
import com.google.ai.edge.gallery.notes.data.Step
import java.io.File
import java.nio.FloatBuffer
import java.util.concurrent.CompletableFuture

private const val TAG = "NotesTranscribe"

/**
 * Step 2: transcribe. English is read first. Pieces that are not clearly English are also read in
 * the speaker's Indian language, one model in memory at a time, then blended so each word appears
 * in the script it belongs to.
 */
class TranscribeStage(private val context: Context, private val repository: NotesRepository) :
  AutoCloseable {
  private var early: CompletableFuture<Result<SpeechReader>>? = null
  private var earlyModel: SpeechModels.Model? = null

  /**
   * Starts opening the English model while the speakers are still being found. Most of the wait for
   * a short recording is opening it. Long recordings gain nothing, so they keep the memory free.
   */
  fun openEarly(recording: Recording, languages: List<SpeechLanguage>) {
    if (early != null || SpeechLanguage.ENGLISH !in languages) return
    if (recording.durationMs >= PhoneFit.WORTH_MEASURING_MS) return
    if (PhoneFit.memoryGb(context) < PhoneFit.ROOMY_GB) return
    val model = SpeechModels.model(context, SpeechLanguage.ENGLISH) ?: return
    earlyModel = model
    early = CompletableFuture.supplyAsync { runCatching { SpeechReader(context, model) } }
  }

  /** If opening it early failed, trying again gives the real error. */
  private fun open(model: SpeechModels.Model): SpeechReader {
    if (earlyModel?.file == model.file) {
      val opened = early?.get()?.getOrNull()
      early = null
      if (opened != null) return opened
    }
    return SpeechReader(context, model)
  }

  /** Closes a model that was opened early and not used. */
  override fun close() {
    early?.thenAccept { it.onSuccess(SpeechReader::close) }
    early = null
  }

  /** Runs [checkpoint] between segments; it may suspend to yield to a live recording. */
  suspend fun run(
    recording: Recording,
    languages: List<SpeechLanguage>,
    checkpoint: suspend (Float) -> Unit,
  ) {
    val segments = repository.dao.getSegments(recording.id)
    SpeechModels.removeReplaced(context)
    // Looked up once, since a download could finish while this runs.
    val models = languages.mapNotNull { l -> SpeechModels.model(context, l)?.let { l to it } }.toMap()
    check(models.isNotEmpty()) { "The speech models were removed" }
    val cache =
      TrackCache(
        File(context.cacheDir, "speech/${recording.id}"),
        models.mapValues { it.value.version },
      )
    val indic = models.keys.filter { it != SpeechLanguage.ENGLISH }
    val hasEnglish = SpeechLanguage.ENGLISH in models
    var share = 0f

    suspend fun read(language: SpeechLanguage, pieces: List<Segment>, end: Float) {
      val start = share
      val missing = pieces.filter { cache.get(it, language) == null }
      if (missing.isNotEmpty()) {
        if (recording.durationMs >= PhoneFit.WORTH_MEASURING_MS) {
          val longest = missing.maxBy { it.endMs - it.startMs }
          PhoneFit.measure(context, models.getValue(language), audio(recording, longest)) {
            checkpoint(start)
          }
        }
        val opened = SystemClock.elapsedRealtime()
        var failed = 0
        open(models.getValue(language)).use { reader ->
          val loaded = SystemClock.elapsedRealtime()
          missing.forEachIndexed { i, piece ->
            val track =
              try {
                readTwice(reader, audio(recording, piece))
              } catch (e: OrtException) {
                // One bad piece should not cost the whole recording, but a model that reads nothing
                // is a real failure.
                if (readsNothing(++failed, missing.size)) throw e
                Log.w(TAG, "$language could not read ${piece.startMs}-${piece.endMs} ms", e)
                Track(IntArray(0), FloatArray(0))
              }
            cache.put(
              piece,
              language,
              if (language == SpeechLanguage.ENGLISH) SpeechBlend.alignEnglish(track) else track,
            )
            checkpoint(start + (end - start) * (i + 1) / missing.size)
          }
          val done = SystemClock.elapsedRealtime()
          Log.i(TAG, "$language: loaded in ${loaded - opened} ms, ${missing.size} read in ${done - loaded} ms")
        }
      }
      share = end
    }

    /** Null if the piece was not read in this language, or could not be. */
    fun heard(piece: Segment, language: SpeechLanguage) =
      cache.get(piece, language)?.takeIf { it.ids.isNotEmpty() }

    fun english(piece: Segment) = heard(piece, SpeechLanguage.ENGLISH)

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
      // Each speaker's longest pieces show which languages they speak.
      val env = OrtEnvironment.getEnvironment()
      fun detector() = SpeechReader.session(env, SpeechModels.bundled(context, "lid.onnx"))
      // Listening takes the detector about half a second per piece, so it does it once.
      val detected = mutableMapOf<Long, FloatArray>()
      val samples = mixed.groupBy { it.voiceId }.values.flatMap(::longest)
      val likely =
        detector().use { detector ->
          samples
            .groupBy { it.voiceId }
            .mapValues { (_, own) ->
              val heard =
                own.map { piece ->
                  checkpoint(share)
                  val audio = audio(recording, piece)
                  val frames =
                    english(piece)?.let(SpeechBlend::unsure) ?: (0..audio.size / FRAME).toList()
                  val scores = score(env, detector, pick(audio, frames))
                  detected[piece.id] = scores
                  minOf(frames.size, LID_FRAMES).toFloat() to indic.associate { it.ordinal to scores[it.ordinal] }
                }
              LanguageVote.shortlist(heard, indic.map { it.ordinal }).map { SpeechLanguage.entries[it] }
            }
        }
      val tried = likely.values.flatten().distinct()
      // With one candidate for every speaker there is nothing to vote on.
      val settled = likely.values.all { it.size == 1 }
      val first = if (settled) mixed else samples
      tried.forEachIndexed { i, l ->
        read(l, first.filter { l in likely.getValue(it.voiceId) }, 0.2f + 0.5f * (i + 1) / tried.size)
      }
      if (settled) mixed.forEach { chosen[it.id] = likely.getValue(it.voiceId).first() }
      else detector().use { detector ->
        suspend fun evidence(piece: Segment, among: List<SpeechLanguage>): LanguageVote.Item {
          checkpoint(share)
          val tracks = among.mapNotNull { l -> heard(piece, l)?.let { l to it } }.toMap()
          if (tracks.isEmpty()) return LanguageVote.Item(piece.voiceId, 0f, emptyMap())
          val part =
            english(piece)?.let { SpeechBlend.nonEnglish(tracks.values, it) }
              ?: SpeechBlend.NonEnglish(
                tracks.values.first().ids.indices.toList(),
                tracks.values.first().ids.size.toFloat(),
              )
          if (part.frames.isEmpty()) return LanguageVote.Item(piece.voiceId, 0f, emptyMap())
          val scored =
            detected.getOrPut(piece.id) {
              score(env, detector, pick(audio(recording, piece), part.frames))
            }
          val scores =
            tracks.entries.associate { (l, t) ->
              val frames = part.frames.filter { it < t.confidence.size }
              val fit = frames.map { t.confidence[it] }.average().toFloat()
              l.ordinal to scored[l.ordinal].coerceAtLeast(-8f) + FIT_WEIGHT * fit
            }
          return LanguageVote.Item(piece.voiceId, part.margin, scores)
        }

        val votes = samples.map { evidence(it, likely.getValue(it.voiceId)) }
        val speakers = LanguageVote.speakers(votes, tried.map { it.ordinal })
        samples.forEachIndexed { i, piece ->
          val among = likely.getValue(piece.voiceId).map { it.ordinal }
          val best = LanguageVote.choose(speakers.getValue(piece.voiceId), votes[i], among)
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

    fun tokens(language: SpeechLanguage?) =
      models[language]?.let { SpeechReader.tokens(context, it.tokens) }.orEmpty()
    val indicTokens = tokens(indic.firstOrNull())
    val englishTokens = tokens(SpeechLanguage.ENGLISH)
    for (piece in segments) {
      val language = chosen[piece.id]
      val en = english(piece)
      val local = language?.let { heard(piece, it) }
      val result =
        when {
          local == null && en == null -> SpeechBlend.Result(SpeechBlend.UNCLEAR, false)
          local == null -> SpeechBlend.Result(SpeechBlend.plain(en!!, englishTokens), false)
          en == null -> SpeechBlend.Result(SpeechBlend.plain(local, indicTokens), true)
          else -> SpeechBlend.blend(local, indicTokens, en, englishTokens)
        }
      val written = if (result.hasIndic && language != null) language else SpeechLanguage.ENGLISH
      repository.dao.setLanguage(piece.id, written.code)
      repository.dao.setText(piece.id, SpeechBlend.withoutNoise(result.text))
    }
    repository.dao.setStep(recording.id, Step.TRANSCRIBED)
    cache.clear()
  }

  private fun readTwice(reader: SpeechReader, audio: FloatArray): Track =
    try {
      reader.read(audio)
    } catch (e: OrtException) {
      Log.w(TAG, "Reading a piece again", e)
      reader.read(audio)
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
    const val LID_FRAMES = LID_SECONDS * Wav.RATE / FRAME
    const val SAMPLE_MS = 60_000L
    const val FIT_WEIGHT = 15f
  }
}

/** In a short note one unreadable piece may be all there is, which does not mean the model fails. */
internal fun readsNothing(failed: Int, pieces: Int) =
  pieces >= 3 && failed == pieces
