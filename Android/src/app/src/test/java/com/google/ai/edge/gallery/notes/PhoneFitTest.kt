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

import com.google.ai.edge.gallery.notes.pipeline.PhoneFit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneFitTest {
  private val tried = mutableListOf<Int>()

  private fun fastest(vararg times: Pair<Int, Long>) = runBlocking {
    val all = times.toMap()
    PhoneFit.fastest(all.keys.toList()) { tried += it; all.getValue(it) }
  }

  @Test
  fun addsThreadsWhileTheyHelp() {
    assertEquals(4, fastest(2 to 1000, 4 to 600, 6 to 640, 8 to 900))
    assertEquals("stops at the first that does not help", listOf(2, 4, 6), tried)
    assertEquals(8, fastest(2 to 1000, 4 to 600, 6 to 450, 8 to 380))
  }

  @Test
  fun aTinyGainIsNotWorthTheHeat() {
    assertEquals(4, fastest(2 to 1000, 4 to 600, 6 to 580))
    assertEquals(2, fastest(2 to 1000, 4 to 1500))
  }

  @Test
  fun neverAsksForMoreThreadsThanCores() {
    assertEquals(listOf(1), PhoneFit.options(1))
    assertEquals(listOf(2, 4), PhoneFit.options(4))
    assertEquals(listOf(2, 4, 6, 8), PhoneFit.options(8))
    assertEquals(listOf(2, 4, 6, 8), PhoneFit.options(10))
  }

  @Test
  fun readsMemoryAsTheSizeOnTheBox() {
    fun reported(gb: Double) = (gb * 1024 * 1024 * 1024).toLong()
    assertEquals(12, PhoneFit.gigabytes(reported(11.3)))
    assertEquals(8, PhoneFit.gigabytes(reported(7.4)))
    assertEquals(6, PhoneFit.gigabytes(reported(5.5)))
  }

  @Test
  fun phonesWithEnoughMemoryKeepTheFullSettings() {
    assertEquals(PhoneFit.Memory(8, 8192, 6000), PhoneFit.memory(12))
    assertEquals(PhoneFit.memory(12), PhoneFit.memory(8))
    val small = PhoneFit.memory(6)
    assertTrue(small.windows < 8)
    // The transcript, the instructions and the longest answer have to fit together.
    assertTrue(small.chunkTokens + 1200 + 400 <= small.promptTokens)
  }
}
