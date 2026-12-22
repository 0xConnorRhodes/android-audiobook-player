package voice.core.sync

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File

/**
 * Where downloaded books live on this device.
 *
 * Downloads always go to app storage, never to a user-chosen folder:
 * the internal app files directory by default, or the app-specific
 * directory on the external SD card when the user turns the SD card
 * toggle on and a card is present. The app-specific external directory
 * needs no storage permission and is removed when the app is
 * uninstalled.
 *
 * Books are never moved when the toggle changes. The library reads
 * both locations, so a book downloaded to one location stays playable
 * after the toggle flips, and deleting a local copy removes it from
 * whichever location holds it.
 */
public class BookStorageRoots(
  public val internalDir: File,
  public val sdDir: File?,
) {

  public fun sdAvailable(): Boolean = sdDir != null

  /** The directory a new download goes to. Falls back to internal storage when no card is present. */
  public fun downloadDir(useSdCard: Boolean): File {
    return if (useSdCard && sdDir != null) sdDir else internalDir
  }

  /** Every directory the local library reads, internal first. */
  public fun libraryDirs(): List<File> {
    return listOfNotNull(internalDir, sdDir).distinctBy { it.absolutePath }
  }

  public fun bookDir(
    root: File,
    folderName: String,
  ): File {
    return File(root, dirName(folderName))
  }

  /** The copies of [folderName] that exist on this device, in either location. */
  public fun existingBookDirs(folderName: String): List<File> {
    return libraryDirs()
      .map { bookDir(it, folderName) }
      .filter { it.isDirectory }
  }

  /** True when a finished (not partial) audio file for the book is on this device. */
  public fun isDownloaded(folderName: String): Boolean {
    return existingBookDirs(folderName).any { dir ->
      dir.walkTopDown().any { file ->
        file.isFile && !file.name.endsWith(PART_SUFFIX) && file.name != PARTIAL_DIR
      }
    }
  }

  /** Removes the book from whichever location holds it. Returns true when anything was deleted. */
  public fun deleteLocal(folderName: String): Boolean {
    var deleted = false
    for (dir in existingBookDirs(folderName)) {
      if (dir.deleteRecursively()) {
        deleted = true
      }
    }
    return deleted
  }

  public companion object {
    public const val PART_SUFFIX: String = ".part"
    public const val PARTIAL_DIR: String = ".partial"

    /** Server folder names become plain directory names; path separators never survive. */
    public fun dirName(folderName: String): String {
      return folderName.replace('/', '_').replace('\\', '_').trim().ifEmpty { "book" }
    }
  }
}

@SingleIn(AppScope::class)
public class BookStorage internal constructor(
  public val roots: BookStorageRoots,
  private val settings: SyncSettings,
) {

  @Inject
  public constructor(
    context: Context,
    settings: SyncSettings,
  ) : this(
    roots = BookStorageRoots(
      internalDir = File(context.applicationContext.filesDir, BOOKS_DIR),
      sdDir = context.applicationContext.getExternalFilesDirs(null)
        .getOrNull(1)
        ?.let { File(it, BOOKS_DIR) },
    ),
    settings = settings,
  )

  public fun sdAvailable(): Boolean = roots.sdAvailable()

  public fun useSdCard(): Boolean = settings.useSdCard.value

  /** The folder a new download of [folderName] goes to, following the current toggle. */
  public fun newBookDir(folderName: String): File {
    return roots.bookDir(roots.downloadDir(useSdCard()), folderName)
  }

  public fun libraryDirs(): List<File> = roots.libraryDirs()

  public fun isDownloaded(folderName: String): Boolean = roots.isDownloaded(folderName)

  public fun deleteLocal(folderName: String): Boolean = roots.deleteLocal(folderName)

  private companion object {
    const val BOOKS_DIR = "books"
  }
}
