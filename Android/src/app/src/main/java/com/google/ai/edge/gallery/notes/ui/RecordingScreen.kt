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

@file:OptIn(ExperimentalMaterial3Api::class)

package com.google.ai.edge.gallery.notes.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.RecordingStatus
import com.google.ai.edge.gallery.notes.data.Segment
import com.google.ai.edge.gallery.notes.data.Step
import com.google.ai.edge.gallery.notes.data.Voice
import com.google.ai.edge.gallery.notes.export.PdfText
import com.google.ai.edge.gallery.ui.common.MarkdownText
import com.google.ai.edge.gallery.ui.common.SmallFilledTonalButton
import com.google.ai.edge.gallery.ui.theme.customColors

@Composable
fun RecordingScreen(
  id: Long,
  viewModel: NotesViewModel,
  onBack: () -> Unit,
  onSpeechModels: () -> Unit,
  onChatModels: () -> Unit,
) {
  val context = LocalContext.current
  val recording by remember(id) { viewModel.recording(id) }.collectAsState(null)
  val segments by remember(id) { viewModel.segments(id) }.collectAsState(emptyList())
  val voiceList by viewModel.voices.collectAsState()
  val voices = remember(voiceList) { voiceList.associateBy { it.id } }
  val player = rememberPlayer()
  var tab by remember { mutableIntStateOf(0) }
  var menu by remember { mutableStateOf(false) }
  var renaming by remember { mutableStateOf(false) }
  var deleting by remember { mutableStateOf(false) }
  var naming by remember { mutableStateOf<Voice?>(null) }
  val current = recording ?: return
  val busy =
    current.status in
      setOf(
        RecordingStatus.RECORDING,
        RecordingStatus.QUEUED,
        RecordingStatus.SPEAKERS,
        RecordingStatus.TRANSCRIBING,
        RecordingStatus.SUMMARIZING,
      )

  val savePdf =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) {
      it?.let { uri -> viewModel.savePdf(uri, current, segments) }
    }
  val message by viewModel.message.collectAsState()
  LaunchedEffect(message) {
    message?.let {
      Toast.makeText(context, it, Toast.LENGTH_LONG).show()
      viewModel.message.value = null
    }
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Text(
            current.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        },
        navigationIcon = {
          IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        },
        actions = {
          IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More options") }
          DropdownMenu(menu, onDismissRequest = { menu = false }) {
            fun pick(action: () -> Unit) {
              menu = false
              action()
            }
            DropdownMenuItem({ Text("Rename") }, onClick = { pick { renaming = true } })
            val exportable = !busy && current.step >= Step.TRANSCRIBED
            DropdownMenuItem(
              { Text("Save as PDF") },
              enabled = exportable,
              onClick = { pick { savePdf.launch(PdfText.fileName(current.title)) } },
            )
            DropdownMenuItem(
              { Text("Share PDF") },
              enabled = exportable,
              onClick = {
                pick { viewModel.sharePdf(current, segments) { context.startActivity(it) } }
              },
            )
            DropdownMenuItem(
              { Text("Share text") },
              onClick = { pick { context.share(current, segments, voices) } },
            )
            val inDiary = current.diaryDay != null
            DropdownMenuItem(
              { Text(if (inDiary) "Move to Notes" else "Move to diary") },
              enabled = !busy,
              onClick = {
                pick {
                  player.release()
                  viewModel.move(current, toDiary = !inDiary)
                  onBack()
                }
              },
            )
            DropdownMenuItem(
              { Text("Summarize again") },
              enabled = !busy && current.step >= Step.TRANSCRIBED,
              onClick = { pick { viewModel.redo(id, Step.TRANSCRIBED) } },
            )
            DropdownMenuItem(
              { Text("Transcribe again") },
              enabled = !busy,
              onClick = { pick { viewModel.redo(id, Step.NONE) } },
            )
            DropdownMenuItem(
              { Text("Delete") },
              enabled = !busy,
              onClick = { pick { deleting = true } },
            )
          }
        },
      )
    }
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
      if (current.status != RecordingStatus.RECORDING) {
        val file = viewModel.audio(current)
        Row(
          Modifier.padding(horizontal = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(onClick = { player.toggle(file) }) {
            if (player.playing) Icon(Icons.Rounded.Pause, "Pause")
            else Icon(Icons.Rounded.PlayArrow, "Play")
          }
          Slider(
            value = player.positionMs.toFloat(),
            onValueChange = { player.seek(it.toInt()) },
            valueRange = 0f..current.durationMs.coerceAtLeast(1).toFloat(),
            modifier = Modifier.weight(1f),
          )
          Text(
            "${formatTime(player.positionMs.toLong())} / ${formatTime(current.durationMs)}",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(start = 12.dp),
          )
        }
      }
      statusText(current)?.let { status ->
        Row(
          Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            status,
            Modifier.weight(1f).padding(end = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
          )
          when (current.status) {
            RecordingStatus.NEEDS_SPEECH_MODEL ->
              SmallFilledTonalButton(onSpeechModels, label = "Languages")
            RecordingStatus.NEEDS_SUMMARY_MODEL ->
              SmallFilledTonalButton(onChatModels, label = "Models")
            else -> {}
          }
          if (!busy) {
            SmallFilledTonalButton(
              { viewModel.retry(current) },
              Modifier.padding(start = 8.dp),
              label = "Retry",
            )
          }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
      }
      PrimaryTabRow(selectedTabIndex = tab) {
        listOf(if (current.diaryDay != null) "Entry" else "Summary", "Transcript").forEachIndexed { i, label ->
          Tab(tab == i, onClick = { tab = i }, text = { Text(label) })
        }
      }
      val bottom = padding.calculateBottomPadding() + 24.dp
      if (tab == 0) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
          SelectionContainer(Modifier.padding(20.dp, 16.dp, 20.dp, bottom)) {
            MarkdownText(current.summary ?: "The summary appears here when it is ready.")
          }
        }
      } else {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp, 8.dp, 8.dp, bottom)) {
          items(segments.filter { it.text != "" }, key = { it.id }) { segment ->
            val voice = segment.voiceId?.let(voices::get)
            val active =
              player.playing && player.positionMs >= segment.startMs && player.positionMs < segment.endMs
            Column(
              Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(
                  if (active) MaterialTheme.colorScheme.surfaceContainerHigh
                  else MaterialTheme.colorScheme.surface
                )
                .clickable { player.play(viewModel.audio(current), segment.startMs.toInt()) }
                .padding(12.dp)
            ) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                if (current.diaryDay == null) Text(
                  voice?.label ?: "Unknown",
                  style = MaterialTheme.typography.labelLarge,
                  color = speakerColor(segment.voiceId),
                  modifier =
                    Modifier.clip(RoundedCornerShape(8.dp))
                      .clickable(enabled = voice != null, onClickLabel = "Name this voice") {
                        naming = voice
                      }
                      .padding(end = 8.dp, top = 4.dp, bottom = 4.dp),
                )
                Text(
                  formatTime(segment.startMs),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Text(segment.text ?: "…", style = MaterialTheme.typography.bodyLarge)
            }
          }
        }
      }
    }
  }

  if (renaming) {
    TextDialog("Rename recording", current.title, "Title", onDismiss = { renaming = false }) {
      viewModel.rename(id, it)
    }
  }
  if (deleting) {
    ConfirmDialog(
      "Delete this recording?",
      "The audio, transcript and summary are removed for good. Saved voices stay.",
      "Delete",
      onDismiss = { deleting = false },
    ) {
      player.release()
      viewModel.delete(current)
      onBack()
    }
  }
  naming?.let { voice ->
    NameVoiceDialog(voice, onDismiss = { naming = null }) { viewModel.nameVoice(voice.id, it) }
  }
}

@Composable
private fun speakerColor(voiceId: Long?) =
  if (voiceId == null) MaterialTheme.colorScheme.onSurfaceVariant
  else MaterialTheme.customColors.taskIconColors.let { it[(voiceId % it.size).toInt()] }

private fun android.content.Context.share(
  recording: Recording,
  segments: List<Segment>,
  voices: Map<Long, Voice>,
) {
  val transcript =
    segments
      .filter { !it.text.isNullOrBlank() }
      .joinToString("\n") {
        val name = if (recording.diaryDay != null) "" else "${voices[it.voiceId]?.label ?: "Unknown"}: "
        "[${formatTime(it.startMs)}] $name${it.text}"
      }
  val text = listOfNotNull("# ${recording.title}", recording.summary, "## Transcript", transcript)
  startActivity(
    Intent.createChooser(
      Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text.joinToString("\n\n")),
      null,
    )
  )
}
