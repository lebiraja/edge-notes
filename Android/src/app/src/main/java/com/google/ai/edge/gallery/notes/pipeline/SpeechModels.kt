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
  ENGLISH("en", "English", 131_652_171),
}

/** Finds speech models: small shared ones ship in the APK, one per language is downloaded. */
object SpeechModels {
  private const val REPO = "NiranjanYadavIN/indicconformer-sherpa-onnx"
  private const val REVISION = "dc0fe4b4f11c4970a76b2935a4191d7da3d128cc"
  private const val FILE = "model.int8.onnx"
  /** Left beside the model folder when a model had to be removed. */
  private const val DAMAGED = "damaged"

  /** Where a model comes from. The size tells a complete file from a partial one. */
  private class Source(
    val repo: String,
    val revision: String,
    val path: String,
    val sizeBytes: Long,
    val tokens: String,
  )

  private val PARAKEET =
    Source(
      "VocaHQ/sherpa-onnx-nemo-parakeet-tdt-ctc-110m-en-int8",
      "43869f73831659dd8b0ccee617ee42474b7aa974",
      FILE,
      SpeechLanguage.ENGLISH.sizeBytes,
      "tokens_en_parakeet.txt",
    )

  /** The first English model. Phones that have it keep using it until the new one is downloaded. */
  private val FASTCONFORMER = Source(REPO, REVISION, "en/$FILE", 174_610_057, "tokens_en.txt")

  private fun latest(language: SpeechLanguage) =
    if (language == SpeechLanguage.ENGLISH) PARAKEET
    else Source(REPO, REVISION, "${language.code}/$FILE", language.sizeBytes, "tokens_indic.txt")

  /** A downloaded model. [version] changes whenever its output could. */
  class Model(val file: File, val tokens: String, val version: String)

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

  private fun find(context: Context, language: SpeechLanguage, source: Source): Model? =
    File(getModelStorageDir(context), "${dirName(language)}/${source.revision}/$FILE")
      .takeIf { it.length() == source.sizeBytes }
      ?.let { Model(it, source.tokens, source.revision.take(8)) }

  /** The newest model on the phone for [language], or null if there is none. */
  fun model(context: Context, language: SpeechLanguage): Model? =
    find(context, language, latest(language))
      ?: if (language == SpeechLanguage.ENGLISH) find(context, language, FASTCONFORMER) else null

  fun isReady(context: Context, language: SpeechLanguage) = model(context, language) != null

  fun isLatest(context: Context, language: SpeechLanguage) =
    find(context, language, latest(language)) != null

  /** Frees the space of a replaced model. Only call this while no speech model is open. */
  fun removeReplaced(context: Context) {
    if (!isLatest(context, SpeechLanguage.ENGLISH)) return
    find(context, SpeechLanguage.ENGLISH, FASTCONFORMER)?.file?.parentFile?.deleteRecursively()
  }

  fun ready(context: Context) = SpeechLanguage.entries.filter { isReady(context, it) }

  /** Languages to transcribe with. Empty if one has to be downloaded first. */
  fun spoken(context: Context): List<SpeechLanguage> =
    choose(
      ready(context),
      SpeechLanguage.entries.filter { isSpoken(context, it) },
      SpeechLanguage.entries.filter { damagedMark(context, it).exists() },
    )

  /** Fewer choices mean fewer wrong guesses, so only languages that are [on] are used. */
  internal fun choose(
    ready: List<SpeechLanguage>,
    on: List<SpeechLanguage>,
    damaged: List<SpeechLanguage>,
  ): List<SpeechLanguage> {
    // Without it, what was said would be written down as if it were one of the other languages.
    if (damaged.any { it in on && it !in ready }) return emptyList()
    return ready.filter { it in on }.ifEmpty { ready }
  }

  /** Removes a file that cannot be used, and remembers that its language is missing. */
  fun discard(file: File) {
    file.delete()
    // The folder is gone if the user removed the language meanwhile.
    file.parentFile?.parentFile?.takeIf { it.isDirectory }?.let { File(it, DAMAGED).createNewFile() }
  }

  private fun damagedMark(context: Context, language: SpeechLanguage) =
    File(File(getModelStorageDir(context), dirName(language)), DAMAGED)

  fun isSpoken(context: Context, language: SpeechLanguage) =
    prefs(context).getBoolean("spoken_${language.code}", true)

  fun setSpoken(context: Context, language: SpeechLanguage, on: Boolean) =
    prefs(context).edit().putBoolean("spoken_${language.code}", on).apply()

  private fun prefs(context: Context) = context.getSharedPreferences("notes", Context.MODE_PRIVATE)

  /** Downloads through Edge Gallery's own worker: resumable, with its progress notification. */
  fun download(context: Context, language: SpeechLanguage) {
    val source = latest(language)
    val input =
      Data.Builder()
        .putString(KEY_MODEL_NAME, "${language.label} speech")
        .putString(
          KEY_MODEL_URL,
          "https://huggingface.co/${source.repo}/resolve/${source.revision}/${source.path}",
        )
        .putString(KEY_MODEL_COMMIT_HASH, source.revision)
        .putString(KEY_MODEL_DOWNLOAD_MODEL_DIR, dirName(language))
        .putString(KEY_MODEL_DOWNLOAD_FILE_NAME, FILE)
        .putLong(KEY_MODEL_TOTAL_BYTES, source.sizeBytes)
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
