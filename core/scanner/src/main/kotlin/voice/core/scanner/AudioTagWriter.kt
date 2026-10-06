package voice.core.scanner

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import voice.core.logging.api.Logger
import java.io.File
import java.io.IOException

@Inject
public class AudioTagWriter internal constructor(
  private val context: Context,
) {

  /**
   * Writes the artist tag of every given file. The file is copied to cache, tagged there and
   * copied back, because jaudiotagger needs a real file and SAF only exposes streams.
   *
   * @return the number of files that could not be written (unsupported format, missing
   *   write permission, ...). Those are logged.
   */
  public suspend fun writeArtist(uris: List<Uri>, artist: String): Int {
    var failures = 0
    for (uri in uris) {
      if (!writeTo(uri, artist)) {
        failures++
      }
    }
    return failures
  }

  private suspend fun writeTo(uri: Uri, artist: String): Boolean = withContext(Dispatchers.IO) {
    val temp = tempFileFor(uri)
    try {
      copyToCache(uri, temp)
      TagEditor.setArtist(temp, artist)
      copyBack(uri, temp)
      true
    } catch (e: Exception) {
      Logger.w(e, "Could not write artist tag to $uri")
      false
    } finally {
      temp.delete()
    }
  }

  private fun copyToCache(uri: Uri, temp: File) {
    val input = context.contentResolver.openInputStream(uri)
      ?: throw IOException("Could not open $uri for reading")
    input.use { source ->
      temp.outputStream().use { target ->
        source.copyTo(target)
      }
    }
  }

  private fun copyBack(uri: Uri, temp: File) {
    val output = context.contentResolver.openOutputStream(uri, "wt")
      ?: throw IOException("Could not open $uri for writing")
    output.use { target ->
      temp.inputStream().use { source ->
        source.copyTo(target)
      }
    }
  }

  private fun tempFileFor(uri: Uri): File {
    // keep the original extension, AudioFileIO picks the reader by extension
    val name = displayName(uri)
    val extension = name.substringAfterLast('.', "").ifBlank { "tmp" }
    return File.createTempFile("tagedit", ".$extension", context.cacheDir)
  }

  private fun displayName(uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
      ?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) {
          cursor.getString(index)?.let { return it }
        }
      }
    return uri.lastPathSegment ?: ""
  }
}
