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

import com.google.ai.edge.gallery.notes.data.Diary
import com.google.ai.edge.gallery.notes.pipeline.SummaryPrompt
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiaryTest {
  private val india = ZoneId.of("Asia/Kolkata")
  private val monday = LocalDate.of(2026, 12, 21)

  private fun at(day: LocalDate, hour: Int, minute: Int = 0): ZonedDateTime =
    day.atTime(hour, minute).atZone(india)

  private fun dayOf(time: ZonedDateTime) = Diary.dayOf(time.toInstant().toEpochMilli(), india)

  private fun due(days: List<Int>, today: Int, written: Set<Long> = emptySet()) =
    Diary.weeksToWrite(
      days.map { monday.toEpochDay() + it },
      written,
      monday.plusDays(today.toLong()),
    )

  @Test
  fun talkingAfterMidnightBelongsToTheDayBefore() {
    assertEquals(monday, dayOf(at(monday, 21)))
    assertEquals(monday, dayOf(at(monday.plusDays(1), 1, 30)))
    assertEquals(monday.plusDays(1), dayOf(at(monday.plusDays(1), 4)))
  }

  @Test
  fun reminderIsAlwaysInTheFuture() {
    val nine = 21 * 60
    assertEquals(at(monday, 21), Diary.nextReminder(at(monday, 8), nine))
    // Exactly at nine, as when the reminder has just fired, the next one is tomorrow.
    assertEquals(at(monday.plusDays(1), 21), Diary.nextReminder(at(monday, 21), nine))
    assertEquals(at(monday.plusDays(1), 21), Diary.nextReminder(at(monday, 23), nine))
  }

  @Test
  fun storyIsWrittenOnceTheWeekIsOver() {
    val week = listOf(monday.toEpochDay())
    assertTrue(due(listOf(0, 1, 5), today = 5).isEmpty())
    assertEquals(week, due(listOf(0, 1, 5), today = 7))
    // Sunday: only once that day's entry is there.
    assertTrue(due(listOf(0, 1), today = 6).isEmpty())
    assertEquals(week, due(listOf(0, 6), today = 6))
  }

  @Test
  fun noStoryForOneEntryOrAWeekAlreadyWritten() {
    assertTrue(due(listOf(2), today = 9).isEmpty())
    assertTrue(due(listOf(0, 1), today = 9, written = setOf(monday.toEpochDay())).isEmpty())
    assertEquals(
      listOf(monday.toEpochDay() - 7, monday.toEpochDay()),
      due(listOf(-7, -6, 0, 1), today = 9),
    )
  }

  @Test
  fun entryLeftInItsOwnLanguageIsNoticed() {
    // What the app wrote for a Tamil entry before this check.
    assertFalse(SummaryPrompt.isEnglish("TITLE: Chemistry Idea\nஇது வேதியியல் என அழைக்கப்படுகிறது"))
    assertFalse(SummaryPrompt.isEnglish("आज सुबह दादी से मिलने गया"))
    assertTrue(SummaryPrompt.isEnglish("I went to the temple with அம்மா this morning. It rained."))
    assertTrue(SummaryPrompt.isEnglish(""))
  }

  @Test
  fun partsOfALongEntryJoinUnderOneTitle() {
    val reply = SummaryPrompt.diaryReply(listOf("TITLE: Beach\nWe swam.", "TITLE: Home\nWe slept."))
    assertEquals("Beach" to "We swam.\n\nWe slept.", SummaryPrompt.parse(reply))
    assertEquals("Just text.", SummaryPrompt.diaryReply(listOf("Just text.")))
  }
}
