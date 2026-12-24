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

package com.google.ai.edge.gallery.notes.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import androidx.core.content.FileProvider
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.Segment
import com.google.ai.edge.gallery.notes.data.Voice
import com.google.ai.edge.gallery.notes.ui.formatTime
import java.io.File
import java.io.OutputStream
import java.text.DateFormat
import java.util.Date

/** Writes a recording's summary and transcript as an A4 PDF. Android's text engine shapes Tamil etc. */
class NotesPdf {
  private val document = PdfDocument()
  private var page: PdfDocument.Page? = null
  private var pageCount = 0
  private var y = 0f
  private var footer = ""

  private val body = paint(10.5f, INK)
  private val title = paint(21f, INK, bold = true)
  private val heading = paint(13.5f, ACCENT, bold = true)
  private val small = paint(9f, MUTED)
  private val rule = paint(1f, RULE)

  fun write(
    recording: Recording,
    segments: List<Segment>,
    voices: Map<Long, Voice>,
    out: OutputStream,
  ) {
    try {
      footer = recording.title.let { if (it.length > 70) it.take(69) + "…" else it }
      val turns = PdfText.turns(segments)
      newPage()
      text(recording.title, title)
      text(details(recording, turns, voices), small, before = 6f)
      line()
      val summary = recording.summary
      if (!summary.isNullOrBlank()) {
        for (block in PdfText.blocks(summary)) {
          val styled = inline(block.text)
          when (block.kind) {
            PdfText.Kind.HEADING -> text(styled, heading, before = 14f, keep = 40f)
            PdfText.Kind.PARAGRAPH -> text(styled, body, before = 5f)
            PdfText.Kind.BULLET -> {
              val indent = 14f * (block.level + 1)
              text(styled, body, before = 4f, indent = indent, marker = block.marker)
            }
          }
        }
      }
      if (turns.isNotEmpty()) {
        if (!summary.isNullOrBlank()) newPage()
        text("Transcript", heading, before = 0f)
        line()
        for (turn in turns) {
          val name =
            if (recording.diaryDay != null) ""
            else turn.voiceId?.let(voices::get)?.label ?: "Unknown"
          text(speaker(name, turn), body, before = 10f, keep = 34f)
          text(turn.text, body, before = 2f)
        }
      }
      finishPage()
      document.writeTo(out)
    } finally {
      document.close()
    }
  }

  private fun details(
    recording: Recording,
    turns: List<PdfText.Turn>,
    voices: Map<Long, Voice>,
  ): String {
    val date =
      DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT)
        .format(Date(recording.createdAt))
    val people = turns.mapNotNull { it.voiceId?.let(voices::get)?.label }.distinct()
    return listOfNotNull(
        "$date  ·  ${PdfText.duration(recording.durationMs)}",
        people.joinToString(", ").ifEmpty { null }?.let { "Speakers: $it" },
      )
      .joinToString("\n")
  }

  private fun speaker(name: String, turn: PdfText.Turn): CharSequence {
    val color = turn.voiceId?.let { VOICES[(it % VOICES.size).toInt()] } ?: MUTED
    return SpannableStringBuilder(name).apply {
      setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      setSpan(ForegroundColorSpan(color), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      val start = length
      append("   ${formatTime(turn.startMs)}")
      setSpan(ForegroundColorSpan(MUTED), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      setSpan(RelativeSizeSpan(0.85f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
  }

  private fun inline(markdown: String): CharSequence {
    val out = SpannableStringBuilder()
    for (run in PdfText.runs(markdown)) {
      val start = out.length
      out.append(run.text)
      if (run.bold) {
        out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      }
    }
    return out
  }

  /**
   * Draws wrapped text, continuing on new pages. [keep] is the room that must be left below the
   * first line, so a heading is never stranded at the bottom of a page.
   */
  private fun text(
    text: CharSequence,
    paint: TextPaint,
    before: Float = 0f,
    indent: Float = 0f,
    marker: String? = null,
    keep: Float = 0f,
  ) {
    if (text.isEmpty()) return
    if (y > TOP) y += before
    var from = 0
    while (from < text.length) {
      val layout = layout(text.subSequence(from, text.length), paint, WIDTH - indent)
      var lines = 0
      while (lines < layout.lineCount && y + layout.getLineBottom(lines) + keep <= BOTTOM) lines++
      if (lines == 0) {
        check(y > TOP) { "A line does not fit on a page" }
        newPage()
        continue
      }
      // Only the text shown on this page is written to it, so search and copy stay correct.
      val end = from + layout.getLineEnd(lines - 1)
      val part =
        if (lines == layout.lineCount) layout else layout(text.subSequence(from, end), paint, WIDTH - indent)
      if (marker != null && from == 0) {
        draw(layout(marker, paint, indent), LEFT + indent - 12f)
      }
      draw(part, LEFT + indent)
      y += part.height
      from = end
    }
  }

  private fun layout(text: CharSequence, paint: TextPaint, width: Float) =
    StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt())
      .setLineSpacing(0f, 1.22f)
      .setIncludePad(false)
      .build()

  private fun draw(layout: StaticLayout, x: Float) {
    canvas().run {
      save()
      translate(x, y)
      layout.draw(this)
      restore()
    }
  }

  private fun line() {
    y += 8f
    canvas().drawRect(LEFT, y, LEFT + WIDTH, y + 0.7f, rule)
    y += 6f
  }

  private fun canvas(): Canvas = page!!.canvas

  private fun newPage() {
    finishPage()
    pageCount++
    page =
      document.startPage(
        PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageCount).create()
      )
    y = TOP
  }

  private fun finishPage() {
    val current = page ?: return
    val number = "Page $pageCount"
    current.canvas.drawText(footer, LEFT, PAGE_HEIGHT - 30f, small)
    current.canvas.drawText(
      number,
      LEFT + WIDTH - small.measureText(number),
      PAGE_HEIGHT - 30f,
      small,
    )
    document.finishPage(current)
    page = null
  }

  private fun paint(size: Float, color: Int, bold: Boolean = false) =
    // Without the last two flags letter widths are rounded to whole points and words run together.
    TextPaint(TextPaint.ANTI_ALIAS_FLAG or TextPaint.SUBPIXEL_TEXT_FLAG or TextPaint.LINEAR_TEXT_FLAG)
      .apply {
        textSize = size
        this.color = color
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
      }

  companion object {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val LEFT = 50f
    private const val WIDTH = PAGE_WIDTH - 2 * LEFT
    private const val TOP = 52f
    private const val BOTTOM = PAGE_HEIGHT - 56f
    private val INK = Color.rgb(0x1F, 0x1F, 0x1F)
    private val MUTED = Color.rgb(0x5F, 0x63, 0x68)
    private val ACCENT = Color.rgb(0x0B, 0x57, 0xD0)
    private val RULE = Color.rgb(0xDA, 0xDC, 0xE0)
    private val VOICES =
      listOf(0xFF0B57D0, 0xFFB3261E, 0xFF146C2E, 0xFF8A4B00, 0xFF7B1FA2, 0xFF00696D).map {
        it.toInt()
      }

    /** Writes the PDF to a temporary file and returns an intent that shares it. */
    fun share(
      context: Context,
      recording: Recording,
      segments: List<Segment>,
      voices: Map<Long, Voice>,
    ): Intent {
      val dir = File(context.cacheDir, "exports").apply { deleteRecursively() }
      check(dir.mkdirs()) { "Could not create the export folder" }
      val file = File(dir, PdfText.fileName(recording.title))
      file.outputStream().use { NotesPdf().write(recording, segments, voices, it) }
      val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
      return Intent.createChooser(
        Intent(Intent.ACTION_SEND)
          .setType("application/pdf")
          .putExtra(Intent.EXTRA_STREAM, uri)
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
          .apply { clipData = ClipData.newRawUri(null, uri) },
        null,
      )
    }
  }
}
