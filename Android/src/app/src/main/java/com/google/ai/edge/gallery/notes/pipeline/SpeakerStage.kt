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
import com.google.ai.edge.gallery.notes.audio.Wav
import com.google.ai.edge.gallery.notes.data.NotesRepository
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.Segment
import com.google.ai.edge.gallery.notes.data.Voice

/** Step 1: who spoke when, and which remembered voice each speaker is. */
class SpeakerStage(private val context: Context, private val repository: NotesRepository) {
  private class Turn(val start: Long, val end: Long, val local: Int?)

  suspend fun run(recording: Recording, onProgress: suspend (Float) -> Unit) {
    val file = repository.audio(recording)
    val total = Wav.samples(file)
    val hop = SpeakerBatch.STEP
    val windows = ((total - SpeakerBatch.WINDOW + hop - 1).coerceAtLeast(0) / hop + 1).toInt()
    val voices = mutableListOf<SpeakerBatch.Voice>()
    VoiceReader(context).use { reader ->
      for (first in 0 until windows step BATCH) {
        val count = minOf(BATCH, windows - first)
        val size = (count - 1) * hop + SpeakerBatch.WINDOW
        voices += reader.read(Wav.read(file, first.toLong() * hop, size), first, count)
        // This also pauses the work while a new recording is running.
        onProgress((first + count) / windows.toFloat())
      }
    }
    val found = SpeakerBatch.turns(voices, SpeakerBatch.group(voices), windows)

    // Grouping uses a fast model. A more accurate one then checks for a person counted twice, and
    // matches saved voices. It only needs up to half a minute per speaker.
    val locals = mutableListOf<LocalSpeaker>()
    val localOf = mutableMapOf<Int, Int>()
    val extractor = VoiceReader.extractor(context, "speaker.onnx")
    try {
      for ((speaker, own) in found.groupBy { it.speaker }) {
        var samples = 0L
        val speech =
          own
            .sortedByDescending { it.end - it.start }
            .takeWhile { t -> (samples < MAX_EMBED).also { samples += t.end - t.start } }
            .map { Wav.read(file, it.start, minOf(it.end - it.start, MAX_EMBED).toInt()) }
        if (speech.sumOf { it.size } < MIN_EMBED) continue
        val embedding = VoiceReader.fingerprint(extractor, speech) ?: continue
        val seconds = own.sumOf { it.end - it.start } / Wav.RATE.toFloat()
        localOf[speaker] = locals.size
        locals += LocalSpeaker(embedding, seconds)
      }
    } finally {
      extractor.release()
    }
    val turns = found.map { Turn(it.start, minOf(it.end, total), localOf[it.speaker]) }

    val clusters = SpeakerLinker.cluster(locals)
    val diary = recording.diaryDay != null
    // Diary speakers are only told apart inside the entry, and never reach the saved voices.
    val voiceOfLocal =
      if (diary) clusters.flatMapIndexed { i, c -> c.members.map { it to i.toLong() } }.toMap()
      else saveVoices(recording, clusters, turns)
    val segments =
      SpeechCuts.join(turns.map { SpeechCuts.Span(it.start, it.end, it.local?.let(voiceOfLocal::get)) })
        .flatMap { span ->
          val from = (span.start - SpeechCuts.PAD).coerceAtLeast(0)
          val to = (span.end + SpeechCuts.PAD).coerceAtMost(total)
          SpeechCuts.split(to - from) { at, count -> Wav.read(file, from + at, count) }
            .map { (a, b) ->
              Segment(
                recordingId = recording.id,
                startMs = (from + a) * 1000 / Wav.RATE,
                endMs = (from + b) * 1000 / Wav.RATE,
                voiceId = if (diary) null else span.voice,
              )
            }
        }
    repository.dao.saveSpeakers(recording.id, segments)
    // Only now, so the lines just saved move along with a merged voice.
    if (!diary) repository.mergeDuplicateVoices()
  }

  private suspend fun saveVoices(
    recording: Recording,
    clusters: List<SpeakerCluster>,
    turns: List<Turn>,
  ): Map<Int, Long> {
    val dao = repository.dao
    val known = dao.getVoices().associateBy { it.id }.toMutableMap()
    val matches =
      SpeakerLinker.match(
        clusters,
        known.mapValues { VoiceMath.fromBytes(it.value.embedding) },
        named = known.values.filter { it.name != null }.map { it.id }.toSet(),
      )
    val result = mutableMapOf<Int, Long>()
    clusters.forEachIndexed { index, cluster ->
      val voice = matches[index]?.let { known.getValue(it) }
      val id =
        if (voice == null) {
          dao.insert(
            Voice(
              embedding = VoiceMath.toBytes(cluster.embedding),
              seconds = cluster.seconds,
              createdAt = System.currentTimeMillis(),
            )
          )
        } else {
          // Learn from confident matches only, so one bad match can't drift a voice.
          val old = VoiceMath.fromBytes(voice.embedding)
          val sure = VoiceMath.similarity(old, cluster.embedding) >= SpeakerLinker.SURE
          if (sure && cluster.seconds >= MIN_LEARN_SECONDS) {
            val weight = voice.seconds.coerceAtMost(MAX_VOICE_WEIGHT)
            val better =
              voice.copy(
                embedding =
                  VoiceMath.toBytes(
                    VoiceMath.blend(old, weight, cluster.embedding, cluster.seconds)
                  ),
                seconds = weight + cluster.seconds,
              )
            dao.update(better)
            // Someone split in two teaches the same voice twice.
            known[voice.id] = better
          }
          voice.id
        }
      cluster.members.forEach { result[it] = id }
      if (!repository.voiceSample(id).exists()) {
        turns
          .filter { it.local in cluster.members }
          .maxByOrNull { it.end - it.start }
          ?.let { repository.saveSample(id, recording, it.start, it.end - it.start) }
      }
    }
    return result
  }

  private companion object {
    /** Windows analysed together. */
    const val BATCH = 8
    const val MAX_EMBED = 30L * Wav.RATE
    const val MIN_EMBED = Wav.RATE * 6 / 10
    const val MIN_LEARN_SECONDS = 5f
    const val MAX_VOICE_WEIGHT = 120f
  }
}
