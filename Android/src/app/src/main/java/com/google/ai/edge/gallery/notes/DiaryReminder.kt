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

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.notes.data.Diary
import com.google.ai.edge.gallery.notes.data.NotesRepository
import dagger.hilt.android.AndroidEntryPoint
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Asks "How was your day?" once a day, unless there is already an entry. Also runs after a restart,
 * an app update or a clock change, which can all lose or misplace the alarm.
 */
@AndroidEntryPoint
class DiaryReminder : BroadcastReceiver() {
  @Inject lateinit var repository: NotesRepository

  override fun onReceive(context: Context, intent: Intent) {
    schedule(context)
    if (intent.action != ACTION_REMIND || !isOn(context)) return
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val today = Diary.today().toEpochDay()
        if (repository.dao.getDiary().none { it.diaryDay == today }) ask(context)
      } catch (e: Exception) {
        Log.e(TAG, "Could not show the diary reminder", e)
      } finally {
        pending.finish()
      }
    }
  }

  private fun ask(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL, "Diary reminder", NotificationManager.IMPORTANCE_HIGH)
    )
    val record =
      PendingIntent.getActivity(
        context,
        NOTIFICATION_ID,
        RecordActivity.diaryIntent(context),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    manager.notify(
      NOTIFICATION_ID,
      NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.live)
        .setContentTitle("How was your day?")
        .setContentText("Tap and start talking.")
        .setContentIntent(record)
        .setAutoCancel(true)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .build(),
    )
  }

  companion object {
    private const val TAG = "DiaryReminder"
    private const val ACTION_REMIND = "app.edgenotes.DIARY_REMIND"
    private const val CHANNEL = "diary"
    private const val NOTIFICATION_ID = 7003
    private const val PREFS = "notes"
    private const val KEY_ON = "diary_reminder"
    private const val KEY_MINUTE = "diary_reminder_minute"
    private const val DEFAULT_MINUTE = 21 * 60

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isOn(context: Context) = prefs(context).getBoolean(KEY_ON, true)

    /** Minutes after midnight. */
    fun minute(context: Context) = prefs(context).getInt(KEY_MINUTE, DEFAULT_MINUTE)

    fun set(context: Context, on: Boolean, minute: Int) {
      prefs(context).edit().putBoolean(KEY_ON, on).putInt(KEY_MINUTE, minute).apply()
      schedule(context)
    }

    fun dismiss(context: Context) =
      context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)

    /** Sets the next alarm, replacing any earlier one. */
    fun schedule(context: Context) {
      val alarms = context.getSystemService(AlarmManager::class.java)
      val alarm =
        PendingIntent.getBroadcast(
          context,
          0,
          Intent(context, DiaryReminder::class.java).setAction(ACTION_REMIND),
          PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
      if (!isOn(context)) {
        alarms.cancel(alarm)
        return
      }
      val at = Diary.nextReminder(ZonedDateTime.now(), minute(context)).toInstant().toEpochMilli()
      // Without exact alarms a sleeping phone can deliver this many minutes late.
      if (alarms.canScheduleExactAlarms()) {
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
      } else {
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
      }
    }
  }
}
