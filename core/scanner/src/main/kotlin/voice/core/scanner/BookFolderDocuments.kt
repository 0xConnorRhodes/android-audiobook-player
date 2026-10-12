package voice.core.scanner

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File

/**
 * Resolve a book's uri to a [DocumentFile] for folder-level operations
 * (cover lookup, cover write-back). Books scanned via the default-folder
 * fallback have file:// ids, for which [DocumentFile.fromTreeUri] throws;
 * route those through the raw File API instead (works with All Files Access).
 */
internal fun bookFolderDocumentFile(context: Context, uri: Uri): DocumentFile? {
  return try {
    if (uri.scheme == "file") {
      uri.path?.let { DocumentFile.fromFile(File(it)) }
    } else {
      DocumentFile.fromTreeUri(context, uri)
    }
  } catch (_: IllegalArgumentException) {
    null
  }
}
