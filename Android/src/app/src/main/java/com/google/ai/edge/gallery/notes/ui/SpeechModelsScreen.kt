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

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import com.google.ai.edge.gallery.GalleryTopAppBar
import com.google.ai.edge.gallery.data.AppBarAction
import com.google.ai.edge.gallery.data.AppBarActionType
import com.google.ai.edge.gallery.data.KEY_MODEL_DOWNLOAD_RECEIVED_BYTES
import com.google.ai.edge.gallery.notes.pipeline.PhoneFit
import com.google.ai.edge.gallery.notes.pipeline.SpeechLanguage
import com.google.ai.edge.gallery.notes.pipeline.SpeechModels
import com.google.ai.edge.gallery.notes.pipeline.SummaryModels
import com.google.ai.edge.gallery.ui.common.SmallFilledTonalButton
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SpeechModelsScreen(onBack: () -> Unit, onChatModels: () -> Unit) {
  val context = LocalContext.current
  var summaryModels by remember { mutableStateOf<List<File>?>(null) }
  var selected by remember { mutableStateOf<File?>(null) }
  LaunchedEffect(Unit) {
    withContext(Dispatchers.IO) {
      val files = SummaryModels.available(context)
      selected = SummaryModels.selected(context)
      summaryModels = files
    }
  }
  Scaffold(
    topBar = {
      GalleryTopAppBar(
        title = "Speech",
        leftAction = AppBarAction(AppBarActionType.NAVIGATE_UP, onBack),
      )
    }
  ) { padding ->
    LazyColumn(Modifier.fillMaxSize().padding(padding)) {
      item {
        Heading("Transcription languages", "Turn on only the languages you speak. The app then guesses between fewer and mixes them up less.")
      }
      items(SpeechLanguage.entries, key = { it.code }) { LanguageRow(it) }
      item { Heading("Summary model", "Runs only while a summary is being written.") }
      items(summaryModels.orEmpty(), key = { it.path }) { file ->
        ListItem(
          modifier =
            Modifier.clickable {
              SummaryModels.select(context, file)
              selected = file
            },
          leadingContent = { RadioButton(selected == file, onClick = null) },
          headlineContent = { Text(file.nameWithoutExtension) },
        )
      }
      item {
        SmallFilledTonalButton(
          onChatModels,
          Modifier.padding(16.dp),
          label = if (summaryModels?.isEmpty() == true) "Download Gemma 4 E2B" else "Manage chat models",
        )
      }
      item { Heading("This phone", remember { phoneFit(context) }) }
    }
  }
}

private fun phoneFit(context: Context): String {
  val gb = PhoneFit.memoryGb(context)
  val measured = PhoneFit.measuredThreads(context)
  val speed =
    if (measured != null) "Transcription uses $measured of ${PhoneFit.cores} cores, the fastest when measured here."
    else "Transcription uses ${PhoneFit.usualThreads} of ${PhoneFit.cores} cores until the first recording over 5 minutes, which is used to find the fastest number."
  val memory =
    if (gb >= PhoneFit.ROOMY_GB) "$gb GB of memory is enough for Gemma 4 E2B."
    else "$gb GB of memory is less than the ${PhoneFit.ROOMY_GB} GB Gemma 4 E2B asks for. Summaries are written in smaller parts, and a smaller chat model is more likely to finish."
  return "$speed $memory"
}

@Composable
private fun Heading(title: String, text: String) {
  androidx.compose.foundation.layout.Column(Modifier.padding(16.dp, 20.dp, 16.dp, 8.dp)) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(
      text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun LanguageRow(language: SpeechLanguage) {
  val context = LocalContext.current
  val work by remember { SpeechModels.work(context, language) }.collectAsState(emptyList())
  val info = work.firstOrNull()
  var ready by remember { mutableStateOf(SpeechModels.isReady(context, language)) }
  var latest by remember { mutableStateOf(SpeechModels.isLatest(context, language)) }
  LaunchedEffect(info?.state) {
    ready = SpeechModels.isReady(context, language)
    latest = SpeechModels.isLatest(context, language)
  }
  var spoken by remember { mutableStateOf(SpeechModels.isSpoken(context, language)) }
  val downloading = !latest && info != null && !info.state.isFinished
  val megabytes = language.sizeBytes / 1_000_000
  ListItem(
    headlineContent = { Text(language.label) },
    supportingContent = {
      if (downloading) {
        val received = info.progress.getLong(KEY_MODEL_DOWNLOAD_RECEIVED_BYTES, 0)
        LinearProgressIndicator(
          progress = { received / language.sizeBytes.toFloat() },
          modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
      } else {
        Text(
          when {
            latest -> "Ready, $megabytes MB"
            info?.state == WorkInfo.State.FAILED -> "Download failed. Try again."
            ready -> "A more accurate model is available, $megabytes MB"
            else -> "$megabytes MB"
          }
        )
      }
    },
    trailingContent = {
      when {
        downloading ->
          IconButton(onClick = { SpeechModels.cancel(context, language) }) {
            Icon(Icons.Rounded.Close, "Cancel ${language.label}")
          }
        ready ->
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (!latest) {
              SmallFilledTonalButton(
                { SpeechModels.download(context, language) },
                Modifier.padding(end = 8.dp),
                label = "Update",
              )
            }
            Switch(
              checked = spoken,
              onCheckedChange = {
                spoken = it
                SpeechModels.setSpoken(context, language, it)
              },
              modifier = Modifier.semantics { contentDescription = "Use ${language.label}" },
            )
            IconButton(
              onClick = {
                SpeechModels.delete(context, language)
                ready = false
                latest = false
              }
            ) {
              Icon(Icons.Rounded.Delete, "Remove ${language.label}")
            }
          }
        else ->
          SmallFilledTonalButton({ SpeechModels.download(context, language) }, label = "Download")
      }
    },
  )
}
