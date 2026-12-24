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

import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.flow.MutableStateFlow

/** Whether the diary is open. Starts locked, and locks again after a minute away from the app. */
class DiaryAccess {
  val open = MutableStateFlow(false)
  private var leftAt = 0L

  fun left() {
    leftAt = SystemClock.elapsedRealtime()
  }

  fun returned() {
    if (SystemClock.elapsedRealtime() - leftAt > GRACE_MS) open.value = false
  }

  private companion object {
    /** Long enough to pick a folder for a PDF without unlocking twice. */
    const val GRACE_MS = 60_000L
  }
}

/** Keep this in the composition for as long as the app is open. */
@Composable
fun DiaryAutoLock(access: DiaryAccess) {
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { access.left() }
  LifecycleEventEffect(Lifecycle.Event.ON_START) { access.returned() }
}

/** Shows [content] only after the phone's fingerprint, face or PIN, if the phone has a screen lock. */
@Composable
fun DiaryLock(access: DiaryAccess, onBack: () -> Unit, content: @Composable () -> Unit) {
  val context = LocalContext.current
  val activity = LocalActivity.current
  DisposableEffect(activity) {
    // Keeps diary text out of the recent-apps preview. Screenshots still work.
    if (Build.VERSION.SDK_INT >= 33) activity?.setRecentsScreenshotEnabled(false)
    onDispose { if (Build.VERSION.SDK_INT >= 33) activity?.setRecentsScreenshotEnabled(true) }
  }
  val open by access.open.collectAsState()
  val secure = remember { context.getSystemService(KeyguardManager::class.java).isDeviceSecure }
  if (open || !secure) {
    content()
    return
  }
  val cancel = remember { CancellationSignal() }
  DisposableEffect(Unit) { onDispose { cancel.cancel() } }
  fun unlock() = context.unlock(cancel) { access.open.value = true }
  LaunchedEffect(Unit) { unlock() }
  Column(
    Modifier.fillMaxSize(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
  ) {
    Icon(
      Icons.Rounded.Lock,
      contentDescription = null,
      modifier = Modifier.size(40.dp),
      tint = MaterialTheme.colorScheme.primary,
    )
    Text("Your diary is locked", style = MaterialTheme.typography.titleMedium)
    Button(onClick = { unlock() }) { Text("Unlock") }
    TextButton(onClick = onBack) { Text("Back to Notes") }
  }
}

private fun Context.unlock(cancel: CancellationSignal, onUnlocked: () -> Unit) {
  BiometricPrompt.Builder(this)
    .setTitle("Open your diary")
    .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
    .build()
    .authenticate(
      cancel,
      mainExecutor,
      object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
          onUnlocked()
      },
    )
}
