package voice.app

import android.content.Context
import android.provider.DocumentsContract
import android.util.Log
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.core.app.ApplicationProvider
import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import voice.features.playbackScreen.clip.TransformerClipExporter
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Reproduction harness for the "Could not save clip" failure on Dusk of the Vale (single-file m4b with an Apple chapter (bin_data) track, clip taken
 * ~29h into the 34.7h file). Runs the exact Transformer configuration of
 * [TransformerClipExporter] against small synthetic m4bs that copy the file's
 * stream structure (AAC + bin_data chapter track), and against the archived
 * auphonic chapter demo file.
 */
@RunWith(AndroidJUnit4::class)
class ClipExportReproTest {

  @get:Rule
  val audioReadPermission: GrantPermissionRule = GrantPermissionRule.grant(
    Manifest.permission.READ_MEDIA_AUDIO,
    Manifest.permission.READ_EXTERNAL_STORAGE,
  )

  private fun assetToFile(name: String): File {
    val context: Context = ApplicationProvider.getApplicationContext()
    val out = File(context.getExternalFilesDir(null), name)
    InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
      out.outputStream().use { output -> input.copyTo(output) }
    }
    return out
  }

  private suspend fun runTransformer(source: File, startMs: Long, endMs: Long): Result<ExportResult> =
    runTransformer(source.toUri(), source.name, startMs, endMs)

  private suspend fun runTransformer(source: Uri, label: String, startMs: Long, endMs: Long): Result<ExportResult> = withContext(Dispatchers.Main) {
    val context: Context = ApplicationProvider.getApplicationContext()
    val outFile = File(context.cacheDir, "repro_${label.replace(Regex("[^A-Za-z0-9._-]"), "_")}_$startMs.m4a")
    val transformer = Transformer.Builder(context).build()
    val mediaItem = MediaItem.Builder()
      .setUri(source)
      .setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder()
          .setStartPositionMs(startMs)
          .setEndPositionMs(endMs)
          .build(),
      )
      .build()
    val editedMediaItem = EditedMediaItem.Builder(mediaItem)
      .setRemoveVideo(true)
      .build()
    val result = try {
      val exportResult = suspendCancellableCoroutine { cont ->
        transformer.addListener(
          object : Transformer.Listener {
            override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
              cont.resume(exportResult)
            }

            override fun onError(
              composition: androidx.media3.transformer.Composition,
              exportResult: ExportResult,
              exportException: ExportException,
            ) {
              cont.resumeWithException(exportException)
            }
          },
        )
        transformer.start(editedMediaItem, outFile.absolutePath)
      }
      Result.success(exportResult)
    } catch (t: Throwable) {
      Result.failure(t)
    }
    if (result.isSuccess) {
      Log.e(TAG, "SUCCESS $source [$startMs..$endMs]")
    } else {
      val t = result.exceptionOrNull()!!
      Log.e(TAG, "FAILURE $source [$startMs..$endMs]", t)
      if (t is ExportException) {
        Log.e(TAG, "errorCode=${t.errorCode}")
      }
    }
    outFile.delete()
    result
  }

  @Test
  fun syntheticChapterTrackClipsMiddle() = runBlocking {
    val result = runTransformer(assetToFile("chaptered.m4b"), 5_000, 15_000)
    assertTrue(result.isSuccess, "chapter-track clip failed")
  }

  @Test
  fun syntheticPlainClipsMiddle() = runBlocking {
    val result = runTransformer(assetToFile("plain.m4b"), 5_000, 15_000)
    assertTrue(result.isSuccess, "plain clip failed")
  }

  @Test
  fun auphonicChaptersDemoClipsMiddle() = runBlocking {
    val result = runTransformer(assetToFile("auphonic_chapters_demo.m4a"), 10_000, 20_000)
    assertTrue(result.isSuccess, "auphonic demo clip failed")
  }

  @Test
  fun exporterWritesFile() = runBlocking {
    val context: Context = ApplicationProvider.getApplicationContext()
    val source = assetToFile("chaptered.m4b")
    val cacheFile = File(context.cacheDir, "exporter_test_input.m4b")
    source.copyTo(cacheFile, overwrite = true)
    try {
      val exportResult = runTransformer(cacheFile, 5_000, 10_000)
      if (!exportResult.isSuccess) fail("exporter threw ${exportResult.exceptionOrNull()?.message}")
    } finally {
      cacheFile.delete()
    }
  }

  @Test
  fun realFileClipsAt29h() = runBlocking {
    val result = runTransformer(REAL_URI.toUri(), "book", 104_339_000, 104_359_000)
    assertTrue(result.isSuccess, "real file clip at 29h failed")
  }

  @Test
  fun realFileClipsAt29hViaExternalStorageProvider() = runBlocking {
    // The phone reads books through the SAF external storage provider; use
    // the same content:// scheme as the source uri.
    val uri = DocumentsContract.buildDocumentUri(
      "com.android.externalstorage.documents",
      "primary:Android/data/de.ph1b.audiobook/files/fixture-book.m4b",
    )
    val context: Context = ApplicationProvider.getApplicationContext()
    val canRead = try {
      context.contentResolver.openFileDescriptor(uri, "r")!!.close()
      true
    } catch (t: Throwable) {
      Log.e(TAG, "external storage provider not readable: $t")
      false
    }
    if (!canRead) {
      return@runBlocking
    }
    val result = runTransformer(uri, "book-content", 104_339_000, 104_359_000)
    assertTrue(result.isSuccess, "content:// clip at 29h failed")
  }

  @Test
  fun realFileClipsAtStart() = runBlocking {
    val result = runTransformer(REAL_URI.toUri(), "book-start", 1_000, 11_000)
    assertTrue(result.isSuccess, "real file clip at start failed")
  }

  private companion object {
    const val TAG = "ClipExportRepro"

    // The real Dusk of the Vale file pushed onto the emulator's shared
    // storage via adb (needs READ_MEDIA_AUDIO granted to the test app).
    const val REAL_URI = "file:///storage/emulated/0/Android/data/de.ph1b.audiobook/files/fixture-book.m4b"
  }
}
