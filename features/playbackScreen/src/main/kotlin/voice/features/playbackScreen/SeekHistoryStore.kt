package voice.features.playbackScreen

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.zacsweers.metro.Inject
import org.json.JSONArray
import org.json.JSONObject
import voice.core.data.BookId
import voice.core.data.ChapterId
import kotlin.math.abs

data class SeekHistoryEntry(
  val chapterId: ChapterId,
  val positionInChapterMs: Long,
)

data class SeekHistoryMenuItem(
  val entry: SeekHistoryEntry,
  val timeLabel: String,
)

/**
 * Playback positions per book, snapshotted right before a seek lands so an
 * accidental seek (e.g. a stray tap on the seek bar) can be undone from the
 * "previous positions" menu in the app bar. Newest first.
 */
@Inject
class SeekHistoryStore(
  context: Application,
) {

  private val prefs: SharedPreferences =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun entries(bookId: BookId): List<SeekHistoryEntry> {
    val raw = prefs.getString(key(bookId), null) ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          val positionMs = obj.getLong(KEY_POSITION)
          if (positionMs > 0) {
            add(SeekHistoryEntry(ChapterId(obj.getString(KEY_CHAPTER)), positionMs))
          }
        }
      }
    }.getOrDefault(emptyList())
  }

  fun add(bookId: BookId, entry: SeekHistoryEntry) {
    if (entry.positionInChapterMs <= 0) return
    val current = entries(bookId)
      .filterNot {
        it.chapterId == entry.chapterId &&
          abs(it.positionInChapterMs - entry.positionInChapterMs) < DEDUP_MS
      }
      .toMutableList()
    current.add(0, entry)
    val arr = JSONArray()
    current.take(MAX_ENTRIES).forEach {
      arr.put(
        JSONObject()
          .put(KEY_CHAPTER, it.chapterId.value)
          .put(KEY_POSITION, it.positionInChapterMs),
      )
    }
    prefs.edit { putString(key(bookId), arr.toString()) }
  }

  private fun key(bookId: BookId) = bookId.value

  companion object {
    private const val PREFS_NAME = "seek_history"
    private const val KEY_CHAPTER = "chapterId"
    private const val KEY_POSITION = "positionMs"
    private const val MAX_ENTRIES = 20
    private const val DEDUP_MS = 1000L
  }
}
