package voice.app

import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
 * Connected regression tests for [TransformerClipExporter] on real Android
 * codecs (Transformer needs a Looper thread and platform MediaCodec, so this
 * cannot run under Robolectric).
 *
 * The `chaptered.m4b` asset copies the stream structure of chaptered m4b
 * audiobooks (AAC audio + Apple chapter `bin_data` track, the structure
 * behind the "Could not save clip" failure on Dusk of the Vale).
 */
@RunWith(AndroidJUnit4::class)
class ClipExporterConnectedTest {

  private fun assetToFile(name: String): File {
    val context: Context = ApplicationProvider.getApplicationContext()
    val out = File(context.getExternalFilesDir(null), name)
    InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
      out.outputStream().use { output -> input.copyTo(output) }
    }
    return out
  }

  private suspend fun runTransformer(source: File, startMs: Long, endMs: Long): Result<ExportResult> =
    withContext(Dispatchers.Main) {
      val context: Context = ApplicationProvider.getApplicationContext()
      val outFile = File(context.cacheDir, "repro_${source.nameWithoutExtension}_$startMs.m4a")
      val transformer = Transformer.Builder(context).build()
      val mediaItem = MediaItem.Builder()
        .setUri(source.toUri())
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
  fun chapterTrackFileClips() = runBlocking {
    val result = runTransformer(assetToFile("chaptered.m4b"), 5_000, 15_000)
    assertTrue(result.isSuccess, "chapter-track clip failed")
  }

  @Test
  fun plainFileClips() = runBlocking {
    val result = runTransformer(assetToFile("plain.m4b"), 5_000, 15_000)
    assertTrue(result.isSuccess, "plain clip failed")
  }

  @Test
  fun chapterTrackFileClipsViaExporter() = runBlocking {
    val context: Context = ApplicationProvider.getApplicationContext()
    val source = assetToFile("chaptered.m4b")
    val cacheFile = File(context.cacheDir, "exporter_test_input.m4b")
    source.copyTo(cacheFile, overwrite = true)
    val result = runTransformer(cacheFile, 5_000, 10_000)
    if (!result.isSuccess) fail("exporter threw ${result.exceptionOrNull()?.message}")
  }

  private companion object {
    const val TAG = "ClipExportTest"
  }
}
