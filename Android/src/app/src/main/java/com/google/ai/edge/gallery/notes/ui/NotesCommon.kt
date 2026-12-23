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

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.RecordingStatus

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
