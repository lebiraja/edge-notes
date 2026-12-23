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

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.ai.edge.gallery.notes.NotesService
import com.google.ai.edge.gallery.ui.theme.customColors
import kotlin.math.sqrt
import kotlinx.coroutines.delay

private val PILL = Color(0xFF1A1C20)
private val WAVE = Color(0xFF8AB4F8)
private const val SAMPLE_MS = 100f
private const val BARS = 72

private enum class Phase {
  STARTING,
  RECORDING,
  SAVED,
  FAILED,
}

/**
 * The recorder that holding power opens: a pill over the current app, or large controls over the
 * wallpaper when locked. Shows no past notes, since anyone can see a lock screen.
 *
 * @param stopping true when this button press ended a recording.
 */
@Composable
fun LiveRecordingScreen(
  locked: Boolean,
  stopping: Boolean,
  onStop: () -> Unit,
  onHide: () -> Unit,
  onFinished: () -> Unit,
) {
  val live by NotesService.live.collectAsState()
  var began by remember { mutableStateOf(live != null) }
  // The service only gives a recording an id once the microphone is running.
  var captured by remember { mutableStateOf((live?.id ?: 0) > 0) }
  LaunchedEffect(live != null, live?.id) {
    if (live != null) began = true
    if ((live?.id ?: 0) > 0) captured = true
  }
  val phase =
    when {
      live != null -> if (captured) Phase.RECORDING else Phase.STARTING
      captured || stopping -> Phase.SAVED
      began -> Phase.FAILED
      else -> Phase.STARTING
    }
  LaunchedEffect(phase) {
    if (phase == Phase.SAVED || phase == Phase.FAILED) {
      // Lets the closing glow finish.
      delay(SWEEP_MS.toLong())
      onFinished()
    }
  }
  var elapsed by remember { mutableLongStateOf(0L) }
  LaunchedEffect(live?.startedAt) {
    val start = live?.startedAt ?: return@LaunchedEffect
    while (true) {
      elapsed = (System.currentTimeMillis() - start).coerceAtLeast(0)
      delay(200)
    }
  }
  val levels = rememberLevels()

  Box(Modifier.fillMaxSize()) {
    if (locked) LockedRecorder(phase, elapsed, levels, onStop)
    else PillRecorder(phase, elapsed, levels, onStop, onHide)
    EdgeGlow(play = stopping || phase == Phase.SAVED)
  }
}

@Composable
private fun PillRecorder(
  phase: Phase,
  elapsed: Long,
  levels: Levels,
  onStop: () -> Unit,
  onHide: () -> Unit,
) {
  val enter = remember { Animatable(0f) }
  LaunchedEffect(Unit) {
    enter.animateTo(1f, spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow))
  }
  Box(
    Modifier.fillMaxSize()
      .background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color.Black.copy(0.45f)))
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClickLabel = "Hide and keep recording",
        onClick = onHide,
      ),
    contentAlignment = Alignment.BottomCenter,
  ) {
    Box(
      Modifier.navigationBarsPadding()
        .padding(horizontal = 24.dp, vertical = 20.dp)
        .graphicsLayer {
          // Rises from the bottom edge as a drop, then stretches into the pill.
          translationY = (1 - enter.value) * 140.dp.toPx()
          scaleX = 0.3f + 0.7f * enter.value
          alpha = (enter.value * 2).coerceIn(0f, 1f)
        }
        .widthIn(max = 420.dp)
        .fillMaxWidth()
        .height(72.dp)
        .background(PILL, CircleShape)
        // Taps on the pill itself must not hide it.
        .clickable(remember { MutableInteractionSource() }, indication = null) {}
    ) {
      AnimatedContent(
        phase,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        contentAlignment = Alignment.Center,
        label = "phase",
      ) { shown ->
        Row(
          Modifier.fillMaxSize().padding(start = 24.dp, end = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          if (shown == Phase.RECORDING) {
            Text(formatTime(elapsed), color = Color.White, style = timer(20))
            Wave(levels, Modifier.weight(1f).height(36.dp))
            StopButton(52.dp, onStop)
          } else {
            Status(shown)
          }
        }
      }
    }
  }
}

@Composable
private fun LockedRecorder(phase: Phase, elapsed: Long, levels: Levels, onStop: () -> Unit) {
  Column(
    Modifier.fillMaxSize()
      // Keeps white text readable on any wallpaper.
      .background(Color.Black.copy(alpha = 0.42f))
      .systemBarsPadding()
      .padding(horizontal = 32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(Modifier.weight(1f))
    AnimatedContent(
      phase,
      transitionSpec = { fadeIn() togetherWith fadeOut() },
      contentAlignment = Alignment.Center,
      label = "phase",
    ) { shown ->
      if (shown == Phase.RECORDING) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text("Recording", color = Color.White, style = MaterialTheme.typography.titleMedium)
          Text(formatTime(elapsed), color = Color.White, style = timer(76))
          Spacer(Modifier.height(24.dp))
          Wave(levels, Modifier.fillMaxWidth().height(72.dp))
        }
      } else {
        Row(
          Modifier.height(72.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          Status(shown)
        }
      }
    }
    Spacer(Modifier.weight(1.1f))
    Box(Modifier.height(148.dp), contentAlignment = Alignment.TopCenter) {
      if (phase == Phase.RECORDING) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          StopButton(84.dp, onStop)
          Spacer(Modifier.height(16.dp))
          Text(
            "Hold power again to stop",
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }
    }
    Spacer(Modifier.height(32.dp))
  }
}

@Composable
private fun Status(phase: Phase) {
  when (phase) {
    Phase.SAVED -> Icon(Icons.Rounded.Check, null, tint = WAVE)
    Phase.FAILED -> Icon(Icons.Rounded.ErrorOutline, null, tint = Color(0xFFF28B82))
    else -> {}
  }
  Text(
    when (phase) {
      Phase.SAVED -> "Saved. Preparing notes"
      Phase.FAILED -> "Couldn't record"
      else -> "Starting"
    },
    color = Color.White,
    style = MaterialTheme.typography.titleMedium,
  )
}

@Composable
private fun StopButton(size: Dp, onStop: () -> Unit) =
  FilledIconButton(
    onClick = onStop,
    modifier = Modifier.size(size),
    colors =
      IconButtonDefaults.filledIconButtonColors(
        containerColor = MaterialTheme.customColors.recordButtonBgColor,
        contentColor = Color.White,
      ),
  ) {
    Icon(Icons.Rounded.Stop, "Stop recording", Modifier.size(size * 0.46f))
  }

/** Fixed-width digits, so the time doesn't jitter as it counts. */
@Composable
private fun timer(size: Int): TextStyle =
  MaterialTheme.typography.displayLarge.copy(
    fontSize = size.sp,
    lineHeight = (size * 1.2f).sp,
    fontWeight = FontWeight.Medium,
    fontFeatureSettings = "tnum",
  )

/** The latest loudness values, newest last, and when the newest arrived. */
private class Levels {
  val values = mutableStateListOf<Float>().apply { repeat(BARS + 1) { add(0f) } }
  var updatedAt = 0L
}

@Composable
private fun rememberLevels(): Levels {
  val levels = remember { Levels() }
  LaunchedEffect(Unit) {
    // Sampled on a clock, not on change, so the wave keeps moving through silence.
    while (true) {
      val time = withFrameMillis { it }
      if (time - levels.updatedAt < SAMPLE_MS) continue
      val level = NotesService.live.value?.level ?: 0f
      // Square root, because hearing isn't linear: quiet speech should still move the wave.
      levels.values.add(sqrt(level.coerceIn(0f, 1f)))
      levels.values.removeAt(0)
      levels.updatedAt = time
    }
  }
  return levels
}

/** A voice wave that slides smoothly to the left as new sound arrives on the right. */
@Composable
private fun Wave(levels: Levels, modifier: Modifier) {
  var frame by remember { mutableLongStateOf(0L) }
  LaunchedEffect(Unit) { while (true) withFrameMillis { frame = it } }
  Canvas(modifier.clipToBounds()) {
    val pitch = 7.dp.toPx()
    val width = 3.5.dp.toPx()
    val slide = ((frame - levels.updatedAt) / SAMPLE_MS).coerceIn(0f, 1f)
    val count = minOf(levels.values.size, (size.width / pitch).toInt() + 2)
    for (i in 0 until count) {
      val x = size.width - (i + slide) * pitch + pitch - width
      val edge = (minOf(x, size.width - x) / (size.width * 0.18f)).coerceIn(0f, 1f)
      val height = (size.height * levels.values[levels.values.size - 1 - i]).coerceAtLeast(width)
      drawRoundRect(
        WAVE,
        topLeft = Offset(x, (size.height - height) / 2),
        size = Size(width, height),
        cornerRadius = CornerRadius(width / 2),
        alpha = edge,
      )
    }
  }
}
