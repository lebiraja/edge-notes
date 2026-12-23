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

package com.google.ai.edge.gallery.notes.ui

import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.google.ai.edge.gallery.notes.audio.Wav
import java.io.File
import kotlinx.coroutines.delay

/** Plays one local file at a time. */
class Player {
  private var media: MediaPlayer? = null
  private var boost: LoudnessEnhancer? = null
  var file by mutableStateOf<File?>(null)
    private set

  var playing by mutableStateOf(false)
    private set

  var positionMs by mutableIntStateOf(0)
    private set

  fun toggle(target: File) {
    if (file == target && playing) {
      media?.pause()
      playing = false
    } else {
      play(target, if (file == target) positionMs else 0)
    }
  }

  fun play(target: File, fromMs: Int) {
    if (file != target || media == null) {
      release()
      media =
        try {
          MediaPlayer().apply {
            setDataSource(target.path)
            prepare()
            boost = quietBoost(target, audioSessionId)
            setOnCompletionListener {
              playing = false
              positionMs = 0
            }
          }
        } catch (_: Exception) {
          return
        }
      file = target
    }
    seek(fromMs)
    media?.start()
    playing = true
  }

  fun seek(ms: Int) {
    positionMs = ms
    media?.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST)
  }

  fun tick() {
    if (playing) media?.let { positionMs = it.currentPosition }
  }

  fun release() {
    boost?.release()
    boost = null
    media?.release()
    media = null
    file = null
    playing = false
    positionMs = 0
  }
}

private const val TARGET_LEVEL = -18f
private const val MAX_BOOST = 40f

/** Plays quiet recordings louder. The saved audio is not changed. */
private fun quietBoost(file: File, session: Int): LoudnessEnhancer? {
  val gain = (TARGET_LEVEL - Wav.speechLevel(file)).coerceAtMost(MAX_BOOST)
  if (gain < 1f) return null
  return runCatching {
      LoudnessEnhancer(session).apply {
        setTargetGain((gain * 100).toInt())
        enabled = true
      }
    }
    .getOrNull()
}

@Composable
fun rememberPlayer(): Player {
  val player = remember { Player() }
  DisposableEffect(Unit) { onDispose { player.release() } }
  LaunchedEffect(player.playing) {
    while (player.playing) {
      player.tick()
      delay(200)
    }
  }
  return player
}
