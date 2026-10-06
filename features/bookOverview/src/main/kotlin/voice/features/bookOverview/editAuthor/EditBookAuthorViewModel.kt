package voice.features.bookOverview.editAuthor

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import voice.core.data.BookId
import voice.core.data.repo.BookRepository
import voice.core.data.toUri
import voice.core.scanner.AudioTagWriter
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import voice.features.bookOverview.bottomSheet.BottomSheetItemViewModel
import voice.features.bookOverview.di.BookOverviewScope

@SingleIn(BookOverviewScope::class)
@ContributesIntoSet(BookOverviewScope::class)
class EditBookAuthorViewModel(
  private val repo: BookRepository,
  private val tagWriter: AudioTagWriter,
) : BottomSheetItemViewModel {

  private val scope = MainScope()

  private val _state = mutableStateOf<EditBookAuthorState?>(null)
  internal val state: State<EditBookAuthorState?> get() = _state

  private val _message = mutableStateOf<Message?>(null)
  internal val message: State<Message?> get() = _message

  override suspend fun items(bookId: BookId): List<BottomSheetItem> {
    return listOf(BottomSheetItem.Author)
  }

  override suspend fun onItemClick(
    bookId: BookId,
    item: BottomSheetItem,
  ) {
    if (item != BottomSheetItem.Author) return
    val book = repo.get(bookId) ?: return
    _state.value = EditBookAuthorState(
      author = book.content.author.orEmpty(),
      bookId = bookId,
    )
  }

  internal fun onDismissEditAuthor() {
    _state.value = null
  }

  internal fun onUpdateEditAuthor(author: String) {
    _state.value = _state.value?.copy(author = author)
  }

  internal fun onConfirmEditAuthor() {
    val state = _state.value
    if (state != null) {
      check(state.confirmButtonEnabled)
      val author = state.author.trim()
      val bookId = state.bookId
      _state.value = null
      scope.launch {
        repo.updateBook(bookId) {
          it.copy(author = author)
        }
        val book = repo.get(bookId)
        val failures = if (book == null) {
          0
        } else {
          tagWriter.writeArtist(
            uris = book.chapters.map { it.id.toUri() },
            artist = author,
          )
        }
        _message.value = Message(failures)
      }
    }
    _state.value = null
  }

  internal fun consumeMessage() {
    _message.value = null
  }

  internal data class Message(val failedFiles: Int)
}
