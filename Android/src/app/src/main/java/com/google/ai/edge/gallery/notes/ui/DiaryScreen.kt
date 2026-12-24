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
import android.os.Build
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.ai.edge.gallery.GalleryTopAppBar
import com.google.ai.edge.gallery.data.AppBarAction
import com.google.ai.edge.gallery.data.AppBarActionType
import com.google.ai.edge.gallery.notes.DiaryReminder
import com.google.ai.edge.gallery.notes.data.Diary
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.Story
import com.google.ai.edge.gallery.ui.theme.customColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM")

@Composable
fun DiaryScreen(viewModel: NotesViewModel, onOpen: (Long) -> Unit, onMenu: (MenuItem) -> Unit) {
  val context = LocalContext.current
  val entries by viewModel.diary.collectAsState()
  val stories by viewModel.stories.collectAsState()
  val live by viewModel.live.collectAsState()
  val message by viewModel.message.collectAsState()
  val snackbar = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  val drawer = rememberDrawerState(DrawerValue.Closed)
  val today = Diary.today()
  var day by rememberSaveable { mutableStateOf(today) }
  var month by rememberSaveable { mutableStateOf(YearMonth.from(today)) }
  var editReminder by remember { mutableStateOf(false) }
  val byDay = remember(entries) { entries.groupBy { it.diaryDay } }

  // The reminder cannot be shown without this permission.
  val askNotifications =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
  LaunchedEffect(Unit) {
    viewModel.resumePending()
    if (
      Build.VERSION.SDK_INT >= 33 &&
        DiaryReminder.isOn(context) &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
  }
  // A new entry always belongs to today, so show today when recording starts.
  LaunchedEffect(live != null) {
    if (live != null) {
      day = today
      month = YearMonth.from(today)
    }
  }
  LaunchedEffect(message) {
    message?.let {
      snackbar.showSnackbar(it)
      viewModel.message.value = null
    }
  }

  AppMenu(drawer, MenuItem.DIARY, onMenu) {
    Scaffold(
      topBar = {
        GalleryTopAppBar(
          title = "Diary",
          leftAction = AppBarAction(AppBarActionType.MENU) { scope.launch { drawer.open() } },
        )
      },
      snackbarHost = { SnackbarHost(snackbar) },
      floatingActionButton = { RecordButton(viewModel, diary = true) },
    ) { padding ->
      LazyColumn(
        Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
        contentPadding =
          PaddingValues(16.dp, 8.dp, 16.dp, padding.calculateBottomPadding() + 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        item {
          MonthCalendar(
            month = month,
            selected = day,
            today = today,
            count = { byDay[it.toEpochDay()]?.size ?: 0 },
            onMonth = { month = it },
            onDay = { day = it },
          )
        }
        item {
          Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
              if (day == today) "Today" else day.format(DAY),
              style = MaterialTheme.typography.titleMedium,
              modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { editReminder = true }) {
              // Read again after the dialog closes.
              Text(remember(editReminder) { reminderLabel(context) })
            }
          }
        }
        val shown = byDay[day.toEpochDay()].orEmpty()
        if (shown.isEmpty()) {
          item {
            Text(
              if (day == today) "How was your day? Tap Record and just talk."
              else "Nothing recorded on this day.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(vertical = 8.dp),
            )
          }
        }
        items(shown, key = { it.id }) { EntryCard(it) { onOpen(it.id) } }
        stories
          .find { it.weekStart == Diary.weekStart(day).toEpochDay() }
          ?.let { story -> item(key = "story") { StoryCard(story) } }
      }
    }
  }
  if (editReminder) ReminderDialog(onDismiss = { editReminder = false })
}

@Composable
private fun MonthCalendar(
  month: YearMonth,
  selected: LocalDate,
  today: LocalDate,
  count: (LocalDate) -> Int,
  onMonth: (YearMonth) -> Unit,
  onDay: (LocalDate) -> Unit,
) {
  val locale = Locale.getDefault()
  Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = { onMonth(month.minusMonths(1)) }) {
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous month")
      }
      Text(
        month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)),
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center,
        modifier = Modifier.weight(1f),
      )
      IconButton(
        enabled = month < YearMonth.from(today),
        onClick = { onMonth(month.plusMonths(1)) },
      ) {
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next month")
      }
    }
    Row {
      DayOfWeek.entries.forEach {
        Text(
          it.getDisplayName(TextStyle.NARROW, locale),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.weight(1f).padding(vertical = 4.dp),
        )
      }
    }
    val first = Diary.weekStart(month.atDay(1))
    generateSequence(first) { it.plusWeeks(1) }
      .takeWhile { it <= month.atEndOfMonth() }
      .forEach { week ->
        Row {
          repeat(7) { i ->
            val date = week.plusDays(i.toLong())
            if (YearMonth.from(date) == month) {
              DayCell(date, date == selected, date == today, date <= today, count(date), Modifier.weight(1f)) {
                onDay(date)
              }
            } else {
              Spacer(Modifier.weight(1f))
            }
          }
        }
      }
  }
}

@Composable
private fun DayCell(
  date: LocalDate,
  selected: Boolean,
  today: Boolean,
  enabled: Boolean,
  entries: Int,
  modifier: Modifier,
  onClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val label =
    date.format(DAY) +
      when (entries) {
        0 -> ""
        1 -> ", 1 entry"
        else -> ", $entries entries"
      }
  Box(
    modifier
      .aspectRatio(1f)
      .padding(3.dp)
      .clip(CircleShape)
      .background(
        when {
          selected -> colors.primary
          entries > 0 -> colors.primaryContainer
          else -> Color.Transparent
        }
      )
      .then(if (today) Modifier.border(2.dp, colors.primary, CircleShape) else Modifier)
      .clickable(enabled = enabled, onClick = onClick)
      .semantics {
        contentDescription = label
        this.selected = selected
      },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      "${date.dayOfMonth}",
      style = MaterialTheme.typography.bodyMedium,
      color =
        when {
          selected -> colors.onPrimary
          entries > 0 -> colors.onPrimaryContainer
          enabled -> colors.onSurface
          else -> colors.onSurface.copy(alpha = 0.38f)
        },
    )
  }
}

@Composable
private fun EntryCard(entry: Recording, onClick: () -> Unit) {
  val context = LocalContext.current
  DiaryCard(Modifier.clickable(onClick = onClick)) {
    Text(entry.title, style = MaterialTheme.typography.titleMedium)
    val time = DateFormat.getTimeFormat(context).format(Date(entry.createdAt))
    Text(
      if (entry.durationMs > 0) "$time, ${formatTime(entry.durationMs)}" else time,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    statusText(entry)?.let {
      Text(
        it,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
      )
    }
    entry.summary?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
  }
}

@Composable
private fun StoryCard(story: Story) {
  val from = LocalDate.ofEpochDay(story.weekStart)
  val short = DateTimeFormatter.ofPattern("d MMM")
  DiaryCard {
    Text(
      "Your week, ${from.format(short)} to ${from.plusDays(6).format(short)}",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.primary,
    )
    Text(story.title, style = MaterialTheme.typography.titleMedium)
    Text(story.text, style = MaterialTheme.typography.bodyLarge)
  }
}

@Composable
private fun DiaryCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.customColors.taskCardBgColor),
    shape = RoundedCornerShape(24.dp),
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).then(modifier),
  ) {
    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
  }
}

private fun reminderLabel(context: android.content.Context): String {
  if (!DiaryReminder.isOn(context)) return "Reminder off"
  val minute = DiaryReminder.minute(context)
  val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
  return "Reminder " +
    LocalTime.of(minute / 60, minute % 60).format(DateTimeFormatter.ofPattern(pattern))
}

@Composable
private fun ReminderDialog(onDismiss: () -> Unit) {
  val context = LocalContext.current
  var on by remember { mutableStateOf(DiaryReminder.isOn(context)) }
  val minute = remember { DiaryReminder.minute(context) }
  val time = rememberTimePickerState(minute / 60, minute % 60, DateFormat.is24HourFormat(context))
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Diary reminder") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text("Ask me every day", Modifier.weight(1f))
          Switch(on, onCheckedChange = { on = it })
        }
        if (on) TimeInput(time)
        Text("You are not asked on days that already have an entry.")
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          DiaryReminder.set(context, on, time.hour * 60 + time.minute)
          onDismiss()
        }
      ) {
        Text("Save")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
