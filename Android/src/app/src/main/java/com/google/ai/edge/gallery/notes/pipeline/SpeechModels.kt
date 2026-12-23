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

package com.google.ai.edge.gallery.notes.pipeline

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.ai.edge.gallery.common.getModelStorageDir
import com.google.ai.edge.gallery.data.KEY_MODEL_COMMIT_HASH
import com.google.ai.edge.gallery.data.KEY_MODEL_DOWNLOAD_FILE_NAME
import com.google.ai.edge.gallery.data.KEY_MODEL_DOWNLOAD_MODEL_DIR
import com.google.ai.edge.gallery.data.KEY_MODEL_NAME
import com.google.ai.edge.gallery.data.KEY_MODEL_TOTAL_BYTES
import com.google.ai.edge.gallery.data.KEY_MODEL_URL
import com.google.ai.edge.gallery.worker.DownloadWorker
import java.io.File
import kotlinx.coroutines.flow.Flow

/** Languages in the order the language detector outputs them. Do not reorder. */
enum class SpeechLanguage(val code: String, val label: String, val sizeBytes: Long) {
  TAMIL("ta", "Tamil", 197_595_513),
  MALAYALAM("ml", "Malayalam", 197_595_555),
  TELUGU("te", "Telugu", 197_595_693),
  KANNADA("kn", "Kannada", 197_595_728),
  HINDI("hi", "Hindi", 197_595_593),
  ENGLISH("en", "English", 174_610_057),
}

/** Finds speech models: small shared ones ship in the APK, one per language is downloaded. */
object SpeechModels {
  private const val REPO = "NiranjanYadavIN/indicconformer-sherpa-onnx"
  private const val REVISION = "dc0fe4b4f11c4970a76b2935a4191d7da3d128cc"
  private const val FILE = "model.int8.onnx"

  /** Copies a bundled model out of the APK once, since native code needs a real file. */
  fun bundled(context: Context, name: String): File {
    val dir = File(context.noBackupFilesDir, "speech").apply { mkdirs() }
    val target = File(dir, name)
    val size = context.assets.open("speech/$name").use { it.available().toLong() }
    if (target.length() != size) {
      val tmp = File(dir, "$name.tmp")
      context.assets.open("speech/$name").use { i -> tmp.outputStream().use { i.copyTo(it) } }
      check(tmp.renameTo(target)) { "Could not unpack $name" }
    }
    return target
  }

  private fun dirName(language: SpeechLanguage) = "notes_asr_${language.code}"

  fun file(context: Context, language: SpeechLanguage) =
    File(getModelStorageDir(context), "${dirName(language)}/$REVISION/$FILE")

  fun isReady(context: Context, language: SpeechLanguage) =
    file(context, language).length() == language.sizeBytes

  fun ready(context: Context) = SpeechLanguage.entries.filter { isReady(context, it) }

  /** Downloaded languages the user speaks. Fewer choices mean fewer wrong guesses. */
  fun spoken(context: Context) =
    ready(context).let { all -> all.filter { isSpoken(context, it) }.ifEmpty { all } }

  fun isSpoken(context: Context, language: SpeechLanguage) =
    prefs(context).getBoolean("spoken_${language.code}", true)

  fun setSpoken(context: Context, language: SpeechLanguage, on: Boolean) =
    prefs(context).edit().putBoolean("spoken_${language.code}", on).apply()

  private fun prefs(context: Context) = context.getSharedPreferences("notes", Context.MODE_PRIVATE)

  /** Downloads through Edge Gallery's own worker: resumable, with its progress notification. */
  fun download(context: Context, language: SpeechLanguage) {
    val input =
      Data.Builder()
        .putString(KEY_MODEL_NAME, "${language.label} speech")
        .putString(
          KEY_MODEL_URL,
          "https://huggingface.co/$REPO/resolve/$REVISION/${language.code}/$FILE",
        )
        .putString(KEY_MODEL_COMMIT_HASH, REVISION)
        .putString(KEY_MODEL_DOWNLOAD_MODEL_DIR, dirName(language))
        .putString(KEY_MODEL_DOWNLOAD_FILE_NAME, FILE)
        .putLong(KEY_MODEL_TOTAL_BYTES, language.sizeBytes)
        .build()
    WorkManager.getInstance(context)
      .enqueueUniqueWork(
        dirName(language),
        ExistingWorkPolicy.KEEP,
        OneTimeWorkRequestBuilder<DownloadWorker>()
          .setInputData(input)
          .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
          .build(),
      )
  }

  fun cancel(context: Context, language: SpeechLanguage) {
    WorkManager.getInstance(context).cancelUniqueWork(dirName(language))
  }

  fun delete(context: Context, language: SpeechLanguage) {
    cancel(context, language)
    File(getModelStorageDir(context), dirName(language)).deleteRecursively()
  }

  fun work(context: Context, language: SpeechLanguage): Flow<List<WorkInfo>> =
    WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(dirName(language))
}
