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

package com.google.ai.edge.gallery.notes.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import com.google.ai.edge.gallery.notes.RecordActivity

/**
 * Makes the app selectable as the phone's assistant, so holding power reaches it even on a locked
 * screen. It only opens [RecordActivity], which starts or stops recording.
 */
class NotesAssistantService : VoiceInteractionService() {
  override fun onLaunchVoiceAssistFromKeyguard() = openRecorder(this)
}

class NotesAssistantSessionService : VoiceInteractionSessionService() {
  override fun onNewSession(args: Bundle?): VoiceInteractionSession =
    object : VoiceInteractionSession(this) {
      init {
        setUiEnabled(false)
      }

      override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        openRecorder(context)
        hide()
      }
    }
}

/** Android requires an assistant to name one. Other apps keep using their own speech recognizer. */
class NotesRecognitionService : RecognitionService() {
  override fun onStartListening(intent: Intent?, listener: Callback) =
    listener.error(SpeechRecognizer.ERROR_CLIENT)

  override fun onCancel(listener: Callback?) {}

  override fun onStopListening(listener: Callback?) {}
}

private fun openRecorder(context: Context) =
  context.startActivity(
    Intent(context, RecordActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  )
