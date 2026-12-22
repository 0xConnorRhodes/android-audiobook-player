package voice.core.documentfile

import android.content.Context
import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding

@ContributesBinding(AppScope::class)
class RealCachedDocumentFileFactory(private val context: Context) : CachedDocumentFileFactory {
  override fun create(uri: Uri): CachedDocumentFile {
    // Plain files (the app storage directories) are read directly;
    // the DocumentsContract queries behind RealCachedDocumentFile only
    // work for content URIs served by a documents provider.
    if (uri.scheme == "file") {
      return FileBasedDocumentFile(java.io.File(uri.path ?: "/"))
    }
    return RealCachedDocumentFile(context = context, uri = uri, preFilledContent = null)
  }
}
