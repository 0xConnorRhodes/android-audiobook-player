package voice.core.sync

import android.app.Application
import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.FolderType
import voice.core.initializer.AppInitializer
import voice.core.logging.api.Logger

/**
 * Registers the app-storage book directories (internal storage and,
 * when a card is present, the SD card) as library roots at startup.
 *
 * This is what frees the library from the folder picker: downloaded
 * books live in these directories and are scanned like any other
 * root folder, whether or not the user ever picks a folder by hand.
 * Existing user-picked folders keep working unchanged.
 */
@ContributesIntoSet(AppScope::class)
@Inject
public class DownloadStorageInitializer(
  private val storage: BookStorage,
  private val audiobookFolders: AudiobookFolders,
) : AppInitializer {

  override fun onAppStart(application: Application) {
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val current = audiobookFolders.all().first()
        val registered = current[FolderType.Root].orEmpty().map { it.uri }.toSet()
        for (dir in storage.libraryDirs()) {
          dir.mkdirs()
          val uri = dir.toUri()
          if (uri !in registered) {
            audiobookFolders.add(uri, FolderType.Root)
          }
        }
      } catch (e: Exception) {
        Logger.e(e, "Failed to register app-storage book folders")
      }
    }
  }
}
