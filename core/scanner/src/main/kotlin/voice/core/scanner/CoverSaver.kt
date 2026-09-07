package voice.core.scanner

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.scale
import androidx.documentfile.provider.DocumentFile
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import voice.core.data.BookId
import voice.core.data.repo.BookRepository
import voice.core.data.toUri
import voice.core.logging.api.Logger
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.uuid.Uuid

@Inject
public class CoverSaver
internal constructor(
  private val repo: BookRepository,
  private val context: Context,
) {

  public suspend fun save(
    bookId: BookId,
    cover: Bitmap,
  ) {
    val newCover = newBookCoverFile()

    val bitmapToSave = withContext(Dispatchers.IO) {
      // scale down if bitmap is too large
      val preferredSize = 1920
      if (max(cover.width, cover.height) > preferredSize) {
        cover.scale(preferredSize, preferredSize)
      } else {
        cover
      }
    }

    withContext(Dispatchers.IO) {
      try {
        FileOutputStream(newCover).use {
          val compressFormat = when (newCover.extension) {
            "png" -> Bitmap.CompressFormat.PNG
            "webp" -> if (Build.VERSION.SDK_INT >= 30) {
              Bitmap.CompressFormat.WEBP_LOSSLESS
            } else {
              @Suppress("DEPRECATION")
              Bitmap.CompressFormat.WEBP
            }
            else -> error("Unhandled image extension for $newCover")
          }
          bitmapToSave.compress(compressFormat, 70, it)
          it.flush()
        }
      } catch (e: IOException) {
        Logger.w(e, "Error at saving image with destination=$newCover")
      }
    }

    setBookCover(newCover, bookId)
    writeCoverToBookFolder(bookId, bitmapToSave)
  }

  // Write the picked cover into the book's media folder (cover.jpg / cover.png)
  // so it syncs back to the server and other players (web, Emacs) see it too.
  private suspend fun writeCoverToBookFolder(
    bookId: BookId,
    cover: Bitmap,
  ) = withContext(Dispatchers.IO) {
    val tree = try {
      DocumentFile.fromTreeUri(context, bookId.toUri())
    } catch (_: IllegalArgumentException) {
      null
    } ?: return@withContext
    if (!tree.isDirectory) return@withContext

    val existing = tree.listFiles().firstOrNull { file ->
      file.isFile && file.name?.lowercase() in COVER_FILE_NAMES
    }
    val fileName = existing?.name?.lowercase() ?: DEFAULT_COVER_FILE_NAME
    val isPng = fileName.endsWith(".png")
    val target = existing
      ?: tree.createFile(if (isPng) "image/png" else "image/jpeg", fileName)
      ?: return@withContext

    try {
      context.contentResolver.openOutputStream(target.uri, "wt")?.use { output ->
        val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        cover.compress(format, 90, output) // quality is ignored for PNG
        output.flush()
      }
    } catch (e: IOException) {
      Logger.w(e, "Error writing cover into book folder as $fileName")
    } catch (e: IllegalStateException) {
      // Some Samsung Devices throw this on content resolver streams
      Logger.w(e, "Error writing cover into book folder as $fileName")
    }
  }

  internal suspend fun newBookCoverFile(): File {
    val coversFolder = withContext(Dispatchers.IO) {
      File(context.filesDir, "bookCovers")
        .also { coverFolder -> coverFolder.mkdirs() }
    }
    return File(coversFolder, "${Uuid.random()}.png")
  }

  internal suspend fun setBookCover(
    cover: File,
    bookId: BookId,
  ) {
    val oldCover = repo.get(bookId)?.content?.cover
    if (oldCover != null) {
      withContext(Dispatchers.IO) {
        oldCover.delete()
      }
    }

    repo.updateBook(bookId) {
      it.copy(cover = cover)
    }
  }

  private companion object {
    val COVER_FILE_NAMES = setOf("cover.jpg", "cover.jpeg", "cover.png")
    const val DEFAULT_COVER_FILE_NAME = "cover.jpg"
  }
}
