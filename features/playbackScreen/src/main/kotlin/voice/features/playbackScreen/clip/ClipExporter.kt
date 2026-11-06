package voice.features.playbackScreen.clip

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import voice.core.logging.api.Logger
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.seconds

fun interface ClipExporter {
  /**
   * Exports the audio between [startMs] and [endMs] of [sourceUri] as a new audio
   * file named [fileName] inside [folderUri] (a SAF tree uri) and returns the uri
   * of the created document.
   */
  suspend fun export(
    sourceUri: Uri,
    startMs: Long,
    endMs: Long,
    folderUri: Uri,
    fileName: String,
  ): Uri
}

@ContributesBinding(AppScope::class)
@Inject
class TransformerClipExporter(
  private val context: Context,
) : ClipExporter {

  override suspend fun export(
    sourceUri: Uri,
    startMs: Long,
    endMs: Long,
    folderUri: Uri,
    fileName: String,
  ): Uri {
    val cacheFile = File(context.cacheDir, "clip_export_${System.currentTimeMillis()}.m4a")
    try {
      // IO-class failures (2000-2008: transient read errors, e.g. the source
      // file racing a sync client) are retried once; codec/muxer errors are
      // permanent and a retry would only burn time.
      try {
        transform(sourceUri, startMs, endMs, cacheFile)
      } catch (e: ExportException) {
        if (e.errorCode !in IO_ERROR_CODES) throw e
        Logger.w(e, "Clip export hit transient I/O error ${e.errorCode}, retrying once")
        cacheFile.delete()
        delay(1.seconds)
        transform(sourceUri, startMs, endMs, cacheFile)
      }
      return withContext(Dispatchers.IO) {
        copyIntoFolder(cacheFile, folderUri, fileName)
      }
    } finally {
      if (!cacheFile.delete()) {
        Logger.w("Could not delete clip temp file ${cacheFile.absolutePath}")
      }
    }
  }

  private suspend fun transform(sourceUri: Uri, startMs: Long, endMs: Long, cacheFile: File) {
    val transformer = Transformer.Builder(context).build()
    val mediaItem = MediaItem.Builder()
      .setUri(sourceUri)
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
    suspendCancellableCoroutine { cont ->
      transformer.addListener(
        object : Transformer.Listener {
          override fun onCompleted(composition: Composition, exportResult: ExportResult) {
            cont.resume(Unit)
          }

          override fun onError(
            composition: Composition,
            exportResult: ExportResult,
            exportException: ExportException,
          ) {
            cont.resumeWithException(exportException)
          }
        },
      )
      transformer.start(editedMediaItem, cacheFile.absolutePath)
      cont.invokeOnCancellation { transformer.cancel() }
    }
  }

  private fun copyIntoFolder(
    cacheFile: File,
    folderUri: Uri,
    fileName: String,
  ): Uri {
    val treeDocumentUri = DocumentsContract.buildDocumentUriUsingTree(
      folderUri,
      DocumentsContract.getTreeDocumentId(folderUri),
    )
    val name = if (fileName.endsWith(FILE_EXTENSION)) fileName else fileName + FILE_EXTENSION
    val documentUri = DocumentsContract.createDocument(
      context.contentResolver,
      treeDocumentUri,
      MIME_TYPE,
      name,
    ) ?: throw IOException("Could not create document in $folderUri")
    context.contentResolver.openOutputStream(documentUri, "w")?.use { output ->
      cacheFile.inputStream().use { input ->
        input.copyTo(output)
      }
    } ?: run {
      context.contentResolver.delete(documentUri, null, null)
      throw IOException("Could not open output stream for $documentUri")
    }
    return documentUri
  }

  private companion object {
    const val FILE_EXTENSION = ".m4a"
    const val MIME_TYPE = "audio/mp4"

    /** Transformer ExportException codes 2000-2008: the I/O error family. */
    val IO_ERROR_CODES = 2000..2008
  }
}
