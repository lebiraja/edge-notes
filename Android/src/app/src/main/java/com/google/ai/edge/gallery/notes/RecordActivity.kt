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

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.google.ai.edge.gallery.notes.ui.LiveRecordingScreen
import com.google.ai.edge.gallery.ui.theme.GalleryTheme

/**
 * What holding power opens when this is the phone's assistant app, and what holding both volume
 * buttons opens when it is their shortcut. Every launch toggles recording: start if idle, stop if
 * recording. The window is see-through, so the current app stays visible, or
 * the wallpaper when the phone is locked. Closing it never stops a recording.
 */
class RecordActivity : ComponentActivity() {
  private val askPermission =
    registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
      if (granted[Manifest.permission.RECORD_AUDIO] == true) NotesService.start(this, forDiary)
      else finish()
    }

  /** Opened from the diary reminder, which only ever starts a recording. */
  private val forDiary
    get() = intent.getBooleanExtra(EXTRA_DIARY, false)

  private var locked by mutableStateOf(false)
  private var stopping by mutableStateOf(false)
  /** Counts recordings started here, so a new one never shows the previous one's state. */
  private var session by mutableIntStateOf(0)

  private val unlocked =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) = updateLocked()
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setShowWhenLocked(true)
    setTurnScreenOn(true)
    val bars = SystemBarStyle.dark(Color.TRANSPARENT)
    enableEdgeToEdge(bars, bars)
    window.isNavigationBarContrastEnforced = false
    updateLocked()
    registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT))
    // A recreated activity (rotation, process restart) is not a new button press.
    if (savedInstanceState == null) toggle()
    setContent {
      GalleryTheme {
        key(session) {
          LiveRecordingScreen(
            locked = locked,
            stopping = stopping,
            onStop = { NotesService.stop(this) },
            onHide = { finish() },
            onFinished = { finish() },
          )
        }
      }
    }
  }

  override fun onResume() {
    super.onResume()
    updateLocked()
  }

  override fun onDestroy() {
    unregisterReceiver(unlocked)
    super.onDestroy()
  }

  private fun updateLocked() {
    locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
    if (locked) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
    else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    toggle()
  }

  private fun toggle() {
    val now = SystemClock.elapsedRealtime()
    if (now - lastToggle < DEBOUNCE_MS) return
    lastToggle = now
    val recording = NotesService.live.value != null
    stopping = recording && !forDiary
    if (!stopping) session++
    when {
      stopping -> NotesService.stop(this)
      recording -> {}
      ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED -> NotesService.start(this, forDiary)
      else ->
        askPermission.launch(
          arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        )
    }
  }

  companion object {
    private const val DEBOUNCE_MS = 800L
    private var lastToggle = -DEBOUNCE_MS
    private const val EXTRA_DIARY = "diary"

    fun diaryIntent(context: Context): Intent =
      Intent(context, RecordActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra(EXTRA_DIARY, true)
  }
}
