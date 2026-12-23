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

import android.graphics.RuntimeShader
import android.os.Build
import android.view.RoundedCorner
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

internal const val SWEEP_MS = 3200
/** Where the power button sits: on the right edge, this far down the screen. */
private const val BUTTON_Y = 0.36f

/**
 * Light that runs around the screen's edge from the power button: blue, with red, yellow and green
 * along the bottom, turning all blue and fading out. It plays once for every new [play] value.
 */
@Composable
fun EdgeGlow(play: Any, modifier: Modifier = Modifier) {
  val sweep = remember(play) { Animatable(0f) }
  LaunchedEffect(play) { sweep.animateTo(1f, tween(SWEEP_MS, easing = LinearEasing)) }
  // Nothing is drawn afterwards, so a long recording costs no extra battery.
  if (sweep.value >= 1f) return
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    ShaderGlow({ sweep.value }, modifier)
  } else {
    Box(
      modifier
        .fillMaxSize()
        .graphicsLayer { alpha = fade(sweep.value) * step(0f, 0.15f, sweep.value) }
        .border(4.dp, Color(0xFF4285F4), RoundedCornerShape(32.dp))
    )
  }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun ShaderGlow(progress: () -> Float, modifier: Modifier) {
  val shader = remember { RuntimeShader(SHADER) }
  val brush = remember { ShaderBrush(shader) }
  val view = LocalView.current
  val radius =
    remember(view) {
      view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
    }
  Canvas(modifier.fillMaxSize()) {
    val t = progress()
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform("radius", radius.toFloat())
    shader.setFloatUniform("unit", density)
    shader.setFloatUniform("button", size.width, size.height * BUTTON_Y)
    shader.setFloatUniform("time", t * SWEEP_MS / 1000f)
    shader.setFloatUniform("reveal", 1.25f * step(0f, 0.28f, t))
    shader.setFloatUniform("color", 1f - step(0.42f, 0.68f, t))
    shader.setFloatUniform("alpha", fade(t))
    drawRect(brush)
  }
}

private fun fade(t: Float) = 1f - step(0.68f, 1f, t)

private fun step(from: Float, to: Float, x: Float): Float {
  val v = ((x - from) / (to - from)).coerceIn(0f, 1f)
  return v * v * (3 - 2 * v)
}

private const val SHADER =
  """
uniform float2 size;
uniform float radius;
uniform float unit;
uniform float2 button;
uniform float time;
uniform float reveal;
uniform float color;
uniform float alpha;

float hash(float2 p) {
  return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
}

half4 main(float2 p) {
  // Distance from the screen's rounded edge, growing inwards.
  float2 q = abs(p - size * 0.5) - size * 0.5 + radius;
  float d = max(0.0, radius - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0)) / unit;
  if (d > 220.0) return half4(0.0);

  float2 uv = p / size;
  float bottom = smoothstep(0.5, 0.95, uv.y) * color;
  float flow = 0.5 + 0.25 * sin(uv.y * 7.0 - time * 3.1 + uv.x * 3.0)
                   + 0.25 * sin(uv.y * 3.0 + time * 2.3 - uv.x * 5.0);

  float rim = exp(-d / 1.7);
  float near = exp(-d / (7.0 + 7.0 * flow + 8.0 * bottom));
  float far = exp(-d / (26.0 + 16.0 * flow + 30.0 * bottom));

  // The front spreads from the power button both ways, brightest where it is arriving.
  float away = distance(p, button) / length(size);
  float lit = 1.0 - smoothstep(reveal - 0.2, reveal, away);
  float front = exp(-pow((away - reveal + 0.12) / 0.07, 2.0)) * (1.0 - smoothstep(0.95, 1.2, reveal));

  float x = uv.x + 0.10 * sin(time * 1.9);
  float3 warm = mix(float3(0.96, 0.26, 0.21), float3(1.0, 0.76, 0.10), smoothstep(0.12, 0.45, x));
  warm = mix(warm, float3(0.20, 0.72, 0.36), smoothstep(0.52, 0.85, x));
  float3 blue = mix(float3(0.10, 0.34, 0.98), float3(0.34, 0.70, 1.0), flow);
  float3 c = mix(blue, warm, bottom);
  c = mix(c, float3(1.0), clamp(rim * 0.6 + front * near * 0.5, 0.0, 1.0));

  float a = (rim * 0.9 + near * 0.62 + far * 0.36) * lit + front * (near * 0.5 + far * 0.35) * lit;
  a = clamp(a, 0.0, 1.0) * alpha;
  // A little noise hides colour bands in the dark parts.
  a = clamp(a + (hash(p) - 0.5) / 128.0 * step(0.004, a), 0.0, 1.0);
  return half4(half3(c * a), half(a));
}
"""
