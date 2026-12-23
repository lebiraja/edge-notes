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

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.ai.edge.gallery.GalleryTopAppBar
import com.google.ai.edge.gallery.data.AppBarAction
import com.google.ai.edge.gallery.data.AppBarActionType
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.RecordingStatus
import com.google.ai.edge.gallery.ui.home.SquareDrawerItem
import com.google.ai.edge.gallery.ui.theme.customColors
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun NotesHomeScreen(
  viewModel: NotesViewModel,
  onOpen: (Long) -> Unit,
  onVoices: () -> Unit,
  onSpeechModels: () -> Unit,
  onEdgeGallery: () -> Unit,
  onChatModels: () -> Unit,
) {
  val context = LocalContext.current
  val recordings by viewModel.recordings.collectAsState()
  val live by viewModel.live.collectAsState()
  val importing by viewModel.importing.collectAsState()
  val message by viewModel.message.collectAsState()
  val snackbar = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  val drawer = rememberDrawerState(DrawerValue.Closed)
  val askPermission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      if (it[Manifest.permission.RECORD_AUDIO] == true) viewModel.record()
      else viewModel.message.value = "Recording needs microphone access"
    }
  val pickAudio =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      uri?.let(viewModel::import)
    }

  LaunchedEffect(Unit) { viewModel.resumePending() }
  LaunchedEffect(message) {
    message?.let {
      snackbar.showSnackbar(it)
      viewModel.message.value = null
    }
  }
  BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

  fun go(action: () -> Unit) {
    scope.launch { drawer.close() }
    action()
  }

  ModalNavigationDrawer(
    drawerState = drawer,
    drawerContent = {
      ModalDrawerSheet {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
          Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            DrawerCard("Voices", "Name the people you record", Icons.Rounded.RecordVoiceOver, 0) {
              go(onVoices)
            }
            DrawerCard("Speech", "Transcription languages", Icons.Rounded.Translate, 1) {
              go(onSpeechModels)
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            DrawerCard("AI chat", "All Edge Gallery features", Icons.Rounded.AutoAwesome, 2) {
              go(onEdgeGallery)
            }
            DrawerCard("Models", "Download and swap chat models", Icons.AutoMirrored.Rounded.ListAlt, 3) {
              go(onChatModels)
            }
          }
        }
      }
    },
  ) {
    Scaffold(
      topBar = {
        GalleryTopAppBar(
          title = "Notes",
          leftAction = AppBarAction(AppBarActionType.MENU) { scope.launch { drawer.open() } },
        )
      },
      snackbarHost = { SnackbarHost(snackbar) },
      floatingActionButton = {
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
                PackageManager.PERMISSION_GRANTED -> viewModel.record()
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
              if (current != null) {
                "Stop ${formatTime((now - current.startedAt).coerceAtLeast(0))}"
              } else {
                "Record"
              }
            )
          },
        )
      },
    ) { padding ->
      LazyColumn(
        Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
        contentPadding =
          PaddingValues(16.dp, 8.dp, 16.dp, padding.calculateBottomPadding() + 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        item {
          Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
              "Recordings",
              style = MaterialTheme.typography.titleMedium,
              modifier = Modifier.weight(1f),
            )
            TextButton(enabled = !importing, onClick = { pickAudio.launch(arrayOf("audio/*")) }) {
              Text(if (importing) "Importing" else "Import audio")
            }
          }
        }
        val list = recordings
        if (list != null && list.isEmpty()) {
          item {
            Box(Modifier.fillParentMaxHeight(0.6f).fillMaxWidth(), Alignment.Center) {
              Text(
                "Your recordings, transcripts and summaries appear here. Everything stays on this phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 32.dp),
              )
            }
          }
        }
        items(list.orEmpty(), key = { it.id }) { RecordingCard(it) { onOpen(it.id) } }
      }
    }
  }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.DrawerCard(
  label: String,
  description: String,
  icon: ImageVector,
  color: Int,
  onClick: () -> Unit,
) {
  SquareDrawerItem(
    label = label,
    description = description,
    icon = icon,
    onClick = onClick,
    modifier = Modifier.weight(1f),
    iconBrush = Brush.linearGradient(MaterialTheme.customColors.taskBgGradientColors[color]),
  )
}

@Composable
private fun RecordingCard(recording: Recording, onClick: () -> Unit) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.customColors.taskCardBgColor),
    shape = RoundedCornerShape(24.dp),
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick),
  ) {
    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(
        recording.title,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      val date =
        remember(recording.createdAt) {
          DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(recording.createdAt))
        }
      Text(
        if (recording.durationMs > 0) "$date, ${formatTime(recording.durationMs)}" else date,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      statusText(recording)?.let {
        Text(
          it,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          style = MaterialTheme.typography.labelMedium,
          color =
            if (recording.status == RecordingStatus.FAILED) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.primary,
        )
      }
      when (recording.status) {
        RecordingStatus.SPEAKERS,
        RecordingStatus.TRANSCRIBING ->
          LinearProgressIndicator(progress = { recording.progress }, Modifier.fillMaxWidth())
        RecordingStatus.SUMMARIZING -> LinearProgressIndicator(Modifier.fillMaxWidth())
        else -> {}
      }
    }
  }
}
