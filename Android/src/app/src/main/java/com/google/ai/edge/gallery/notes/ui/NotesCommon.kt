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

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.RecordingStatus
import com.google.ai.edge.gallery.ui.theme.customColors
import kotlinx.coroutines.delay

fun formatTime(ms: Long): String {
  val s = ms / 1000
  return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
  else "%d:%02d".format(s / 60, s % 60)
}

fun statusText(recording: Recording): String? {
  val percent = "${(recording.progress * 100).toInt()}%"
  return when (recording.status) {
    RecordingStatus.RECORDING -> "Recording"
    RecordingStatus.QUEUED -> "Waiting"
    RecordingStatus.SPEAKERS -> "Finding speakers $percent"
    RecordingStatus.TRANSCRIBING -> "Transcribing $percent"
    RecordingStatus.SUMMARIZING -> "Summarizing"
    RecordingStatus.NEEDS_SPEECH_MODEL -> "Download a speech language to transcribe"
    RecordingStatus.NEEDS_SUMMARY_MODEL -> "Download a chat model to summarize"
    RecordingStatus.FAILED -> recording.error ?: "Failed"
    RecordingStatus.DONE -> null
  }
}

/** Starts a recording, or stops the one that is running. Asks for the microphone the first time. */
@Composable
fun RecordButton(viewModel: NotesViewModel, diary: Boolean = false) {
  val context = LocalContext.current
  val live by viewModel.live.collectAsState()
  val askPermission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      if (it[Manifest.permission.RECORD_AUDIO] == true) viewModel.record(diary)
      else viewModel.message.value = "Recording needs microphone access"
    }
  val current = live
  var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(current != null) {
    while (current != null) {
      now = System.currentTimeMillis()
      delay(500)
    }
  }
  ExtendedFloatingActionButton(
    onClick = {
      when {
        current != null -> viewModel.stop()
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED -> viewModel.record(diary)
        else ->
          askPermission.launch(
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
          )
      }
    },
    containerColor = MaterialTheme.customColors.recordButtonBgColor,
    contentColor = Color.White,
    icon = { Icon(if (current != null) Icons.Rounded.Stop else Icons.Rounded.Mic, null) },
    text = {
      Text(
        if (current != null) "Stop ${formatTime((now - current.startedAt).coerceAtLeast(0))}"
        else "Record"
      )
    },
  )
}

@Composable
fun TextDialog(
  title: String,
  initial: String,
  label: String,
  hint: String? = null,
  onDismiss: () -> Unit,
  onSave: (String) -> Unit,
) {
  var text by remember { mutableStateOf(initial) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        singleLine = true,
      )
    },
    confirmButton = {
      TextButton(
        enabled = text.isNotBlank(),
        onClick = {
          onSave(text)
          onDismiss()
        },
      ) {
        Text("Save")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
fun ConfirmDialog(
  title: String,
  text: String,
  action: String,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = {
      TextButton(
        onClick = {
          onConfirm()
          onDismiss()
        }
      ) {
        Text(action)
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
