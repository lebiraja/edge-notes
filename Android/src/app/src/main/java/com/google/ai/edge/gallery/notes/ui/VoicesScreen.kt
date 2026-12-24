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

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.GalleryTopAppBar
import com.google.ai.edge.gallery.data.AppBarAction
import com.google.ai.edge.gallery.data.AppBarActionType
import com.google.ai.edge.gallery.notes.data.Voice

@Composable
fun VoicesScreen(viewModel: NotesViewModel, onBack: () -> Unit) {
  val voices by viewModel.voices.collectAsState()
  val player = rememberPlayer()
  var naming by remember { mutableStateOf<Voice?>(null) }
  var deleting by remember { mutableStateOf<Voice?>(null) }
  Scaffold(
    topBar = {
      GalleryTopAppBar(
        title = "Voices",
        leftAction = AppBarAction(AppBarActionType.NAVIGATE_UP, onBack),
      )
    }
  ) { padding ->
    LazyColumn(Modifier.fillMaxSize().padding(padding)) {
      item {
        Text(
          if (voices.isEmpty()) {
            "New voices are added here after each recording."
          } else {
            "Play a voice and name it. The name is used in every past and future recording, and each new recording helps recognise that person better."
          },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(16.dp),
        )
      }
      items(voices, key = { it.id }) { voice ->
        val sample = viewModel.voiceSample(voice.id)
        ListItem(
          leadingContent = {
            IconButton(enabled = sample.exists(), onClick = { player.toggle(sample) }) {
              if (player.playing && player.file == sample) {
                Icon(Icons.Rounded.Pause, "Pause ${voice.label}")
              } else {
                Icon(Icons.Rounded.PlayArrow, "Play ${voice.label}")
              }
            }
          },
          headlineContent = { Text(voice.label) },
          supportingContent = {
            if (!sample.exists()) Text("A clip is added after this voice is in a new note")
            else if (voice.name == null) Text("Not named yet")
          },
          trailingContent = {
            androidx.compose.foundation.layout.Row {
              IconButton(onClick = { naming = voice }) {
                Icon(Icons.Rounded.Edit, "Name ${voice.label}")
              }
              IconButton(onClick = { deleting = voice }) {
                Icon(Icons.Rounded.Delete, "Delete ${voice.label}")
              }
            }
          },
        )
      }
    }
  }
  naming?.let { voice ->
    NameVoiceDialog(voice, onDismiss = { naming = null }) { viewModel.nameVoice(voice.id, it) }
  }
  deleting?.let { voice ->
    ConfirmDialog(
      "Forget ${voice.label}?",
      "Their lines become \"Unknown\", and they count as a new speaker next time.",
      "Forget",
      onDismiss = { deleting = null },
    ) {
      player.release()
      viewModel.deleteVoice(voice.id)
    }
  }
}

@Composable
fun NameVoiceDialog(voice: Voice, onDismiss: () -> Unit, onSave: (String) -> Unit) {
  TextDialog(
    title = "Who is ${voice.label}?",
    initial = voice.name.orEmpty(),
    label = "Name",
    hint = "Use an existing name to merge the two voices.",
    onDismiss = onDismiss,
    onSave = onSave,
  )
}
