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

package com.google.ai.edge.gallery.notes.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/** Diary dates. Days are stored as epoch days, so changing time zone never moves an entry. */
object Diary {
  /** Talking after midnight is still about the day that just ended. */
  private const val DAY_STARTS_AT_HOUR = 4L
  private const val MIN_ENTRIES_FOR_STORY = 2

  fun dayOf(ms: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime().minusHours(DAY_STARTS_AT_HOUR).toLocalDate()

  fun today(): LocalDate = dayOf(System.currentTimeMillis())

  /** Weeks run from Monday to Sunday. */
  fun weekStart(day: LocalDate): LocalDate =
    day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

  /**
   * Weeks that need a story: finished, with enough entries and none written yet. A Sunday entry
   * finishes its week the same evening.
   */
  fun weeksToWrite(entryDays: List<Long>, written: Set<Long>, today: LocalDate): List<Long> =
    entryDays
      .groupBy { weekStart(LocalDate.ofEpochDay(it)).toEpochDay() }
      .filter { (week, days) ->
        val sunday = week + 6
        val over = today.toEpochDay() > sunday || days.contains(sunday)
        over && days.size >= MIN_ENTRIES_FOR_STORY && week !in written
      }
      .keys
      .sorted()

  /** The next time the clock shows [minuteOfDay], always later than [now]. */
  fun nextReminder(now: ZonedDateTime, minuteOfDay: Int): ZonedDateTime {
    fun on(day: LocalDate) = day.atTime(minuteOfDay / 60, minuteOfDay % 60).atZone(now.zone)
    val today = on(now.toLocalDate())
    return if (today.isAfter(now)) today else on(now.toLocalDate().plusDays(1))
  }
}
