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

package com.google.ai.edge.gallery.notes

import com.google.ai.edge.gallery.notes.audio.Decimator
import com.google.ai.edge.gallery.notes.audio.Resampler
import com.google.ai.edge.gallery.notes.audio.Wav
import com.google.ai.edge.gallery.notes.data.Segment
import com.google.ai.edge.gallery.notes.export.PdfText
import com.google.ai.edge.gallery.notes.pipeline.LanguageVote
import com.google.ai.edge.gallery.notes.pipeline.LocalSpeaker
import com.google.ai.edge.gallery.notes.pipeline.SpeakerBatch
import com.google.ai.edge.gallery.notes.pipeline.SpeakerCluster
import com.google.ai.edge.gallery.notes.pipeline.SpeakerLinker
import com.google.ai.edge.gallery.notes.pipeline.SpeechBlend
import com.google.ai.edge.gallery.notes.pipeline.SpeechCuts
import com.google.ai.edge.gallery.notes.pipeline.SpeechLanguage
import com.google.ai.edge.gallery.notes.pipeline.SummaryPrompt
import com.google.ai.edge.gallery.notes.pipeline.Track
import com.google.ai.edge.gallery.notes.pipeline.TrackCache
import com.google.ai.edge.gallery.notes.pipeline.VoiceMath
import com.google.gson.Gson
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelineLogicTest {
  private fun v(vararg x: Float) = VoiceMath.normalize(x)

  @Test
  fun sameVoiceInTwoWindowsBecomesOneSpeaker() {
    val clusters =
      SpeakerLinker.cluster(
        listOf(
          LocalSpeaker(v(1f, 0f, 0f), 20f),
          LocalSpeaker(v(0f, 1f, 0f), 15f),
          LocalSpeaker(v(0.9f, 0.2f, 0f), 10f),
        )
      )
    assertEquals(setOf(setOf(0, 2), setOf(1)), clusters.map { it.members.toSet() }.toSet())
  }

  @Test
  fun shortNoiseNeverCreatesASpeaker() {
    val clusters =
      SpeakerLinker.cluster(
        listOf(
          LocalSpeaker(v(1f, 0f, 0f), 20f),
          LocalSpeaker(v(0f, 0f, 1f), 1f),
          LocalSpeaker(v(0.5f, 0.8f, 0f), 1f),
        )
      )
    assertEquals(1, clusters.size)
    assertEquals(listOf(0, 2), clusters[0].members)
  }

  @Test
  fun knownVoicesMatchOneToOneAndStrangersDoNot() {
    val clusters =
      SpeakerLinker.cluster(
        listOf(
          LocalSpeaker(v(1f, 0f, 0f, 0f), 20f),
          LocalSpeaker(v(0.45f, 0.9f, 0f, 0f), 10f),
          LocalSpeaker(v(0f, 0f, 0f, 1f), 9f),
        )
      )
    assertEquals(3, clusters.size)
    val match = SpeakerLinker.match(clusters, mapOf(7L to v(0.8f, 0.6f, 0f, 0f)))
    assertEquals(mapOf(1 to 7L), match)
  }

  @Test
  fun namedPersonSplitInTwoIsNotANewSpeaker() {
    val me = v(1f, 0f, 0f)
    val halves =
      listOf(SpeakerCluster(v(0.8f, 0.6f, 0f), 20f), SpeakerCluster(v(0.7f, -0.7f, 0f), 10f))
    assertEquals(mapOf(0 to 7L, 1 to 7L), SpeakerLinker.match(halves, mapOf(7L to me), setOf(7L)))
    // An unnamed voice stays one to one, and a weak match is still someone else.
    assertEquals(mapOf(0 to 7L), SpeakerLinker.match(halves, mapOf(7L to me)))
    val weak = listOf(halves[0], SpeakerCluster(v(0.55f, -0.83f, 0f), 10f))
    assertEquals(mapOf(0 to 7L), SpeakerLinker.match(weak, mapOf(7L to me), setOf(7L)))
  }

  @Test
  fun onlySureDuplicatesJoinANamedVoice() {
    val named = mapOf(1L to v(1f, 0f, 0f), 2L to v(0f, 1f, 0f))
    val unnamed = mapOf(3L to v(0.9f, 0.3f, 0f), 4L to v(0.3f, 0.9f, 0f), 5L to v(0.5f, 0f, 0.86f))
    assertEquals(mapOf(3L to 1L, 4L to 2L), SpeakerLinker.duplicates(named, unnamed))
    assertTrue(SpeakerLinker.duplicates(emptyMap(), unnamed).isEmpty())
  }

  @Test
  fun embeddingSurvivesStorage() {
    val e = v(0.1f, -0.7f, 0.3f)
    assertArrayEquals(e, VoiceMath.fromBytes(VoiceMath.toBytes(e)), 0f)
  }

  private fun languages(items: List<LanguageVote.Item>, allowed: List<Int>): List<Int> {
    val speakers = LanguageVote.speakers(items, allowed)
    return items.map { LanguageVote.choose(speakers.getValue(it.speaker), it, allowed) }
  }

  @Test
  fun unclearPieceFollowsItsSpeakerButClearOneCanSwitch() {
    fun scores(best: Int, lead: Float) = (0..4).associateWith { if (it == best) 0f else -lead }
    val items =
      listOf(
        LanguageVote.Item(1, 28f, scores(0, 7f)),
        LanguageVote.Item(1, 16f, scores(3, 3f)),
        LanguageVote.Item(1, 0f, emptyMap()),
        LanguageVote.Item(1, 60f, scores(4, 9f)),
        LanguageVote.Item(2, 90f, scores(2, 6f)),
      )
    assertEquals(0, languages(items.take(3), listOf(0, 1, 2, 3, 4))[1])
    assertEquals(4, languages(items, listOf(0, 1, 2, 3, 4))[3])
    assertEquals(2, languages(items, listOf(0, 1, 2, 3, 4))[4])
    assertTrue(languages(items, listOf(0, 1)).all { it in 0..1 })
  }

  private class Heard(val ids: IntArray, val p: FloatArray) {
    fun track() = Track(ids, p)
  }

  private class Golden(val lang: String, val indic: Heard, val en: Heard, val text: String)

  /** Real model output for public test clips, with the text the reference script produced. */
  @Test
  fun mixedSpeechMatchesTheReference() {
    val cases =
      Gson().fromJson(
        javaClass.getResource("/blend_golden.json")!!.readText(),
        Array<Golden>::class.java,
      )
    fun tokens(name: String) =
      File("src/main/assets/speech/$name").readLines().filter { it.isNotEmpty() }.map {
        it.substringBeforeLast(' ')
      }
    val indic = tokens("tokens_indic.txt")
    val english = tokens("tokens_en.txt")
    for (c in cases) {
      val en = SpeechBlend.alignEnglish(c.en.track())
      assertEquals(c.text, SpeechBlend.blend(c.indic.track(), indic, en, english).text)
    }
    val pureTelugu = cases.first { it.lang == "te" }
    assertTrue(
      SpeechBlend.nonEnglish(
          listOf(pureTelugu.indic.track()),
          SpeechBlend.alignEnglish(pureTelugu.en.track()),
        )
        .margin > 30f
    )
  }

  @Test
  fun savedModelOutputIsReadBack() {
    val dir = File.createTempFile("tracks", "").apply { delete() }
    val piece = Segment(id = 3, recordingId = 1, startMs = 0, endMs = 900, voiceId = null)
    TrackCache(dir).put(piece, SpeechLanguage.TAMIL, Track(intArrayOf(4, 9), floatArrayOf(-0.5f, 0f)))
    val back = TrackCache(dir).get(piece, SpeechLanguage.TAMIL)!!
    assertArrayEquals(intArrayOf(4, 9), back.ids)
    assertArrayEquals(floatArrayOf(-0.5f, 0f), back.confidence, 0f)
    assertNull(TrackCache(dir).get(piece, SpeechLanguage.HINDI))
    TrackCache(dir).clear()
    assertTrue(!dir.exists())
  }

  @Test
  fun chunksKeepEveryLineInOrderWithinTheLimit() {
    val lines = List(200) { "Speaker 1: " + "வணக்கம் meeting $it ".repeat(5) }
    val chunks = SummaryPrompt.chunk(lines, 1000)
    assertEquals(lines, chunks.flatMap { it.split("\n") })
    assertTrue(chunks.all { SummaryPrompt.estimateTokens(it) <= 1100 })
  }

  @Test
  fun replyTitleIsSplitFromBody() {
    assertEquals(
      "Launch plan" to "## Overview\nText",
      SummaryPrompt.parse("**TITLE: Launch plan**\n\n## Overview\nText"),
    )
    assertNull(SummaryPrompt.parse("## Overview\nText").first)
  }

  @Test
  fun onlyShortSoloRecordingsAreMemos() {
    val minute = 60_000L
    assertTrue(SummaryPrompt.isMemo(minute, listOf(1L to 50_000L)))
    assertTrue("a stray second voice", SummaryPrompt.isMemo(minute, listOf(1L to 45_000L, 2L to 2_000L)))
    assertTrue("unrecognised bits", SummaryPrompt.isMemo(minute, listOf(1L to 9_000L, null to 4_000L)))
    assertFalse("a conversation", SummaryPrompt.isMemo(minute, listOf(1L to 30_000L, 2L to 20_000L)))
    assertFalse("a long talk", SummaryPrompt.isMemo(6 * minute, listOf(1L to 5 * minute)))
    assertFalse("nobody recognised", SummaryPrompt.isMemo(minute, listOf(null to 4_000L)))
    assertFalse("silence", SummaryPrompt.isMemo(minute, emptyList()))
  }

  @Test
  fun memoTasksAreAddedOnlyWhenThereAreSome() {
    val note = "TITLE: Bank\nThe bank opens at ten."
    assertEquals(note, SummaryPrompt.memoReply(note, "NONE"))
    assertEquals(note, SummaryPrompt.memoReply(note, "- None."))
    assertEquals(
      "$note\n\n## To do\n- Call Ravi\n- Buy milk",
      SummaryPrompt.memoReply(note, "Here are the tasks:\n* Call Ravi\n- Buy milk\n- Call Ravi"),
    )
  }

  @Test
  fun wavCutOffMidRecordingStillReads() {
    val file = File.createTempFile("cut", ".wav")
    val tone = FloatArray(16000) { (0.5 * sin(2 * PI * 440 * it / 16000)).toFloat() }
    Wav.write(file, tone)
    // Simulates a crash: more audio on disk than the header says.
    RandomAccessFile(file, "rw").use {
      it.seek(it.length())
      it.write(ByteArray(32000))
    }
    assertEquals(2000, Wav.durationMs(file))
    Wav.repairHeader(file)
    val read = Wav.read(file, 0, 16000)
    assertTrue(read.indices.all { abs(read[it] - tone[it]) < 0.001f })
    assertEquals(8000, Wav.read(file, 24000, 16000).size)
    file.delete()
  }

  @Test
  fun resamplerKeepsLengthAndPitchAcrossBuffers() {
    for (rate in listOf(8000, 16000, 44100, 48000)) {
      val r = Resampler(rate)
      val input = FloatArray(rate * 2) { (10000 * sin(2 * PI * 300 * it / rate)).toFloat() }
      val out =
        (input.indices step 1000).flatMap {
          r.process(input.copyOfRange(it, minOf(it + 1000, input.size))).toList()
        }
      assertTrue("$rate gave ${out.size}", abs(out.size - 32000) < 20)
      val crossings = out.zipWithNext().count { (a, b) -> a < 0 && b >= 0 }
      assertTrue("$rate gave $crossings", crossings in 597..603)
    }
  }

  @Test
  fun turnsJoinOnlyForTheSameVoiceAndShortPauses() {
    fun s(a: Int, b: Int, v: Long?) = SpeechCuts.Span(a * 16000L, b * 16000L, v)
    assertEquals(
      listOf(s(0, 7, 1), s(7, 9, 2), s(9, 12, 1), s(15, 16, 1)),
      SpeechCuts.join(listOf(s(0, 3, 1), s(4, 7, 1), s(7, 9, 2), s(9, 12, 1), s(15, 16, 1))),
    )
  }

  @Test
  fun longSpeechIsCutInThePause() {
    val length = 30 * 16000
    val audio = FloatArray(length) { if (it in 260000..264000) 0f else 0.3f }
    val parts =
      SpeechCuts.split(length.toLong()) { at, n -> audio.copyOfRange(at.toInt(), at.toInt() + n) }
    assertEquals(2, parts.size)
    assertTrue(parts[0].second in 260000..264000)
    assertEquals(0L to length.toLong(), parts[0].first to parts[1].second)
  }

  @Test
  fun decimatorKeepsSpeechAndRemovesWhatWouldFoldBack() {
    fun level(hz: Int): Double {
      val d = Decimator()
      val input = FloatArray(48000) { (10000 * sin(2 * PI * hz * it / 48000)).toFloat() }
      val out = (0 until 48000 step 4801).flatMap { d.process(input.copyOfRange(it, minOf(it + 4801, 48000))).toList() }
      assertTrue("$hz gave ${out.size}", abs(out.size - 16000) <= 1)
      return kotlin.math.sqrt(out.drop(100).sumOf { it.toDouble() * it } / out.size) / 7071
    }
    assertTrue(level(300) in 0.97..1.03)
    assertTrue(level(4000) in 0.95..1.05)
    assertTrue(level(10000) < 0.01)
  }

  @Test
  fun summaryMarkdownBecomesPdfBlocks() {
    val blocks = PdfText.blocks("## Key points\n- **Asha**: call\n  - before 5\n1. First\n\n---\nDone.")
    assertEquals(listOf("Key points", "**Asha**: call", "before 5", "First", "Done."), blocks.map { it.text })
    assertEquals(listOf(null, "•", "•", "1.", null), blocks.map { it.marker })
    assertEquals(1, blocks[2].level)
    assertEquals(
      listOf(PdfText.Run("Asha", true), PdfText.Run(": call", false)),
      PdfText.runs("**Asha**: call"),
    )
  }

  @Test
  fun oneSpeakersPiecesJoinButOthersDoNot() {
    fun s(from: Long, to: Long, voice: Long, text: String?) =
      Segment(recordingId = 1, startMs = from, endMs = to, voiceId = voice, text = text)
    val turns =
      PdfText.turns(
        listOf(s(0, 20_000, 1, "a"), s(20_500, 30_000, 1, "b"), s(30_000, 31_000, 1, ""), s(31_000, 40_000, 2, "c"), s(60_000, 61_000, 2, "d"))
      )
    assertEquals(listOf("a b", "c", "d"), turns.map { it.text })
  }

  @Test
  fun pdfNamesAreSafeAndDurationsReadable() {
    assertEquals("Plan A B திட்டம்.pdf", PdfText.fileName("Plan A/B: திட்டம்?"))
    assertEquals("Notes.pdf", PdfText.fileName("///"))
    assertEquals("1 h 30 min", PdfText.duration(5_400_000))
    assertEquals("41 s", PdfText.duration(41_400))
  }

  private class GoldenVoice(val w: Int, val active: String, val e: FloatArray, val s: Float)

  private class GoldenSpeakers(
    val windows: Int,
    val voices: List<GoldenVoice>,
    val labels: IntArray,
    val turns: List<LongArray>,
  )

  /** A three-person test meeting, grouped the same way as the reference script. */
  @Test
  fun batchedSpeakersMatchTheReference() {
    val golden =
      Gson().fromJson(
        javaClass.getResource("/speaker_golden.json")!!.readText(),
        GoldenSpeakers::class.java,
      )
    val voices =
      golden.voices.map { v ->
        SpeakerBatch.Voice(v.w, BooleanArray(v.active.length) { v.active[it] == '1' }, v.e, v.s)
      }
    val labels = SpeakerBatch.group(voices)
    // Speakers may be numbered differently, but must be the same people.
    val names = labels.zip(golden.labels.toList()).distinct()
    assertEquals(3, names.size)
    val turns = SpeakerBatch.turns(voices, labels, golden.windows)
    assertEquals(
      golden.turns.map { it[2] },
      turns.map { names.toMap().getValue(it.speaker).toLong() },
    )
    // An exact tie between two windows may land one frame earlier or later.
    golden.turns.zip(turns).forEach { (expected, turn) ->
      assertEquals(expected[0].toFloat(), turn.start.toFloat(), SpeakerBatch.FRAME.toFloat())
      assertEquals(expected[1].toFloat(), turn.end.toFloat(), SpeakerBatch.FRAME.toFloat())
    }
  }

  @Test
  fun ninetyMinutesOfVoicesGroupQuickly() {
    val random = java.util.Random(1)
    val people = List(5) { FloatArray(192) { random.nextGaussian().toFloat() } }
    val voices =
      List(1600) { i ->
        val noisy = FloatArray(192) { people[i % 5][it] + 0.5f * random.nextGaussian().toFloat() }
        SpeakerBatch.Voice(i, BooleanArray(589), VoiceMath.normalize(noisy), 5f)
      }
    val start = System.nanoTime()
    val labels = SpeakerBatch.group(voices)
    assertEquals(5, labels.withIndex().map { it.index % 5 to it.value }.distinct().size)
    assertTrue((System.nanoTime() - start) < 10_000_000_000)
  }
}
