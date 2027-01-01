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
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.ai.edge.gallery.MainActivity
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.notes.audio.MicInput
import com.google.ai.edge.gallery.notes.audio.Wav
import com.google.ai.edge.gallery.notes.data.CrashGuard
import com.google.ai.edge.gallery.notes.data.NotesRepository
import com.google.ai.edge.gallery.notes.data.Recording
import com.google.ai.edge.gallery.notes.data.RecordingStatus
import com.google.ai.edge.gallery.notes.data.Step
import com.google.ai.edge.gallery.notes.pipeline.BrokenSpeechModel
import com.google.ai.edge.gallery.notes.pipeline.SpeakerStage
import com.google.ai.edge.gallery.notes.pipeline.SpeechModels
import com.google.ai.edge.gallery.notes.pipeline.SummaryStage
import com.google.ai.edge.gallery.notes.pipeline.TranscribeStage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "NotesService"

/** What is being recorded right now, for the UI. */
data class LiveRecording(val id: Long, val startedAt: Long, val level: Float = 0f)

/**
 * Records, then processes. It is one service because Android blocks starting a new foreground
 * service from the background: after "stop", the running service just changes type instead.
 */
@AndroidEntryPoint
class NotesService : Service() {
  @Inject lateinit var repository: NotesRepository

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private var recordJob: Job? = null
  @Volatile private var processJob: Job? = null
  @Volatile private var stopRequested = false
  private var note = "Starting"
  private lateinit var wakeLock: PowerManager.WakeLock

  override fun onBind(intent: Intent?) = null

  override fun onCreate() {
    super.onCreate()
    getSystemService(NotificationManager::class.java)
      .createNotificationChannel(
        NotificationChannel(CHANNEL, "Recording and notes", NotificationManager.IMPORTANCE_LOW)
      )
    wakeLock =
      getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "edgenotes:work")
        .apply { setReferenceCounted(false) }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_START -> startRecording(intent.getBooleanExtra(EXTRA_DIARY, false))
      ACTION_STOP -> {
        stopRequested = true
        if (recordJob?.isActive != true && processJob?.isActive != true) stopIfIdle()
      }
      else -> {
        if (!goForeground("Preparing notes")) return START_NOT_STICKY
        startProcessing()
      }
    }
    return START_NOT_STICKY
  }

  private fun startRecording(diary: Boolean) {
    if (recordJob?.isActive == true) return
    if (
      ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
        PackageManager.PERMISSION_GRANTED
    ) {
      stopIfIdle()
      return
    }
    stopRequested = false
    live_.value = LiveRecording(id = 0, startedAt = System.currentTimeMillis())
    if (!goForeground("Recording")) {
      live_.value = null
      return
    }
    recordJob =
      scope.launch(Dispatchers.IO) {
        try {
          record(diary)
        } catch (e: Exception) {
          Log.e(TAG, "Recording failed", e)
        } finally {
          live_.value = null
          withContext(NonCancellable) { repository.recoverInterrupted() }
        }
        goForeground("Preparing notes")
        startProcessing()
      }
  }

  private suspend fun record(diary: Boolean) {
    if (repository.freeBytes() < MIN_FREE_BYTES) {
      alert("Not recording: storage is full", "Free up some space, then try again.")
      return
    }
    var mic = openMic()
    try {
      vibrate(1)
      val recording = repository.newRecording(RecordingStatus.RECORDING, diary = diary)
      if (diary) DiaryReminder.dismiss(this)
      live_.value = LiveRecording(recording.id, recording.createdAt)
      Wav.Writer(repository.audio(recording)).use { out ->
        var reads = 0
        while (!stopRequested && scope.isActive) {
          val samples =
            try {
              mic.read()
            } catch (e: IllegalStateException) {
              // The audio system can restart during a long meeting. Carry on in the same file.
              Log.w(TAG, "Microphone lost, reopening", e)
              mic.close()
              mic = openMic()
              continue
            }
          out.write(samples, samples.size)
          val peak = samples.maxOfOrNull { abs(it.toInt()) } ?: 0
          live_.value = live_.value?.copy(level = peak / 32768f)
          if (++reads % READS_PER_SPACE_CHECK == 0 && repository.freeBytes() < MIN_FREE_BYTES) {
            alert("Recording stopped: storage is full", "Everything up to now is saved.")
            break
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: IllegalStateException) {
      alert("Recording stopped", "The microphone is not available. Anything recorded is saved.")
      throw e
    } finally {
      mic.close()
      vibrate(2)
    }
  }

  private suspend fun openMic(): MicInput {
    var attempt = 0
    while (true) {
      try {
        return MicInput().also { mic ->
          try {
            mic.start()
          } catch (e: IllegalStateException) {
            mic.close()
            throw e
          }
        }
      } catch (e: IllegalStateException) {
        if (++attempt == MIC_ATTEMPTS || stopRequested) throw e
        delay(500)
      }
    }
  }

  private fun alert(title: String, text: String) {
    getSystemService(NotificationManager::class.java)
      .notify(
        ALERT_ID,
        NotificationCompat.Builder(this, CHANNEL)
          .setSmallIcon(R.drawable.live)
          .setContentTitle(title)
          .setContentText(text)
          .setAutoCancel(true)
          .build(),
      )
  }

  private fun startProcessing() {
    // Always queue a run after the current one, so audio saved just as it ends is not missed.
    val previous = processJob
    lateinit var job: Job
    job =
      scope.launch(start = CoroutineStart.LAZY) {
        previous?.join()
        // Audio saved before a crash or a dead battery is picked up here.
        repository.recoverInterrupted(createdBefore = PROCESS_START)
        while (true) {
          val next = repository.dao.nextPending() ?: break
          process(next)
        }
        writeStories()
        if (processJob === job) stopIfIdle()
      }
    processJob = job
    job.start()
  }

  /** Turns finished diary weeks into stories. One that fails is tried again on a later run. */
  private suspend fun writeStories() {
    for ((week, entries) in repository.weeksToWrite()) {
      live.first { it == null }
      update("Writing your week")
      try {
        if (!SummaryStage(this, repository).writeStory(week, entries)) return
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        Log.e(TAG, "Writing the week failed", e)
        return
      }
    }
  }

  private suspend fun process(recording: Recording) {
    val dao = repository.dao
    var stage = RecordingStatus.SPEAKERS
    // Never compete with a live recording for memory or CPU.
    suspend fun report(progress: Float) {
      live.first { it == null }
      dao.setStatus(recording.id, stage, progress)
      update("${stageLabel(stage)} ${(progress * 100).toInt()}%")
    }
    val guard = CrashGuard(File(noBackupFilesDir, "working"))
    /** One recording that crashes the app must not be picked first again forever. */
    suspend fun canStart(step: Int): Boolean {
      if (guard.start("${recording.id} $step")) return true
      Log.e(TAG, "The app died ${CrashGuard.MAX_TRIES} times on ${recording.id} after step $step")
      val error = "The app stopped ${CrashGuard.MAX_TRIES} times while working on this recording"
      dao.setStatus(recording.id, RecordingStatus.FAILED, error = error)
      return false
    }
    val transcribe = TranscribeStage(this, repository)
    try {
      var step = recording.step
      if (step < Step.SPEAKERS) {
        if (!canStart(step)) return
        report(0f)
        transcribe.openEarly(recording, SpeechModels.spoken(this))
        timed(recording, stage) { SpeakerStage(this, repository).run(recording, ::report) }
        step = Step.SPEAKERS
      }
      if (step < Step.TRANSCRIBED) {
        val languages = SpeechModels.spoken(this)
        if (languages.isEmpty()) {
          dao.setStatus(recording.id, RecordingStatus.NEEDS_SPEECH_MODEL)
          return
        }
        if (!canStart(step)) return
        stage = RecordingStatus.TRANSCRIBING
        report(0f)
        timed(recording, stage) { transcribe.run(recording, languages, ::report) }
        step = Step.TRANSCRIBED
      }
      if (step < Step.SUMMARIZED) {
        if (!canStart(step)) return
        stage = RecordingStatus.SUMMARIZING
        report(0f)
        if (!timed(recording, stage) { SummaryStage(this, repository).run(recording, ::report) }) {
          dao.setStatus(recording.id, RecordingStatus.NEEDS_SUMMARY_MODEL)
          return
        }
      }
      dao.setStatus(recording.id, RecordingStatus.DONE, 1f)
    } catch (e: CancellationException) {
      throw e
    } catch (e: BrokenSpeechModel) {
      Log.e(TAG, "${e.file.path} is damaged and has to be downloaded again", e)
      SpeechModels.discard(e.file)
      dao.setStatus(recording.id, RecordingStatus.NEEDS_SPEECH_MODEL)
    } catch (e: Throwable) {
      Log.e(TAG, "Processing ${recording.id} failed at $stage", e)
      dao.setStatus(recording.id, RecordingStatus.FAILED, error = "${stageLabel(stage)}: ${e.message}")
    } finally {
      guard.finish()
      transcribe.close()
    }
  }

  private inline fun <T> timed(recording: Recording, stage: RecordingStatus, block: () -> T): T {
    val start = SystemClock.elapsedRealtime()
    return block().also {
      val ms = SystemClock.elapsedRealtime() - start
      Log.i(TAG, "$stage took $ms ms for ${recording.durationMs} ms of audio")
    }
  }

  private fun stageLabel(status: RecordingStatus) =
    when (status) {
      RecordingStatus.SPEAKERS -> "Finding speakers"
      RecordingStatus.TRANSCRIBING -> "Transcribing"
      else -> "Summarizing"
    }

  private fun stopIfIdle() {
    if (live_.value != null) return
    if (wakeLock.isHeld) wakeLock.release()
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  private fun goForeground(text: String): Boolean {
    note = text
    val type =
      if (live_.value != null) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
      else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
    return try {
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
      wakeLock.acquire(MAX_WORK_MS)
      true
    } catch (e: Exception) {
      Log.e(TAG, "Could not run in the foreground", e)
      stopSelf()
      false
    }
  }

  private fun update(text: String) {
    if (live_.value != null || text == note) return
    note = text
    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
  }

  private fun notification(): Notification {
    val recording = live_.value
    val open =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
      )
    val builder =
      NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.live)
        .setContentTitle(note)
        .setContentIntent(open)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
    if (recording != null) {
      val stop =
        PendingIntent.getService(
          this,
          1,
          Intent(this, NotesService::class.java).setAction(ACTION_STOP),
          PendingIntent.FLAG_IMMUTABLE,
        )
      builder.setUsesChronometer(true).setWhen(recording.startedAt).addAction(0, "Stop", stop)
    }
    return builder.build()
  }

  private fun vibrate(times: Int) {
    val pattern = if (times == 1) longArrayOf(0, 60) else longArrayOf(0, 60, 120, 60)
    getSystemService(VibratorManager::class.java)
      .defaultVibrator
      .vibrate(VibrationEffect.createWaveform(pattern, -1))
  }

  /** Android caps this kind of background work per day; the queue resumes when the app opens. */
  override fun onTimeout(startId: Int, fgsType: Int) {
    processJob?.cancel()
    stopIfIdle()
  }

  override fun onDestroy() {
    stopRequested = true
    scope.cancel()
    if (wakeLock.isHeld) wakeLock.release()
    super.onDestroy()
  }

  companion object {
    /** Recordings newer than this belong to this run of the app, so they were not cut off. */
    private val PROCESS_START = System.currentTimeMillis()
    private const val CHANNEL = "notes"
    private const val NOTIFICATION_ID = 7001
    private const val ALERT_ID = 7002
    /** About an hour of audio, and room for the phone itself to keep working. */
    private const val MIN_FREE_BYTES = 200_000_000L
    private const val READS_PER_SPACE_CHECK = 100
    private const val MIC_ATTEMPTS = 20
    private const val ACTION_START = "start"
    private const val ACTION_STOP = "stop"
    private const val EXTRA_DIARY = "diary"
    private const val ACTION_PROCESS = "process"
    private const val MAX_WORK_MS = 12L * 60 * 60 * 1000

    private val live_ = MutableStateFlow<LiveRecording?>(null)
    val live: StateFlow<LiveRecording?> = live_

    private fun send(context: Context, action: String, diary: Boolean = false) {
      val intent =
        Intent(context, NotesService::class.java).setAction(action).putExtra(EXTRA_DIARY, diary)
      // Stopping never needs a new foreground start: the service is already running.
      if (action == ACTION_STOP) context.startService(intent)
      else ContextCompat.startForegroundService(context, intent)
    }

    fun start(context: Context, diary: Boolean = false) = send(context, ACTION_START, diary)

    fun stop(context: Context) = send(context, ACTION_STOP)

    /** Works through everything queued. Call while the app is visible. */
    fun process(context: Context) = send(context, ACTION_PROCESS)
  }
}
