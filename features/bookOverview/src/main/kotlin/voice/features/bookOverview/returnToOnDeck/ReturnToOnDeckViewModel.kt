package voice.features.bookOverview.returnToOnDeck

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import voice.core.data.BookId
import voice.core.logging.api.Logger
import voice.core.playback.PlayerController
import voice.core.scanner.MediaScanTrigger
import voice.core.sync.OnDeckApi
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import voice.features.bookOverview.bottomSheet.BottomSheetItemViewModel
import voice.features.bookOverview.di.BookOverviewScope
import voice.features.bookOverview.onDeck.OnDeckViewModel

@SingleIn(BookOverviewScope::class)
@ContributesIntoSet(BookOverviewScope::class)
class ReturnToOnDeckViewModel(
  private val api: OnDeckApi,
  private val mediaScanTrigger: MediaScanTrigger,
  private val playerController: PlayerController,
  private val onDeckViewModel: OnDeckViewModel,
) : BottomSheetItemViewModel {

  private val scope = MainScope()

  private val _state = mutableStateOf<ReturnToOnDeckViewState?>(null)
  internal val state: State<ReturnToOnDeckViewState?> get() = _state

  override suspend fun items(bookId: BookId): List<BottomSheetItem> {
    return if (OnDeckApi.phoneFolderName(bookId) == null) {
      emptyList()
    } else {
      listOf(BottomSheetItem.ReturnToOnDeck)
    }
  }

  override suspend fun onItemClick(
    bookId: BookId,
    item: BottomSheetItem,
  ) {
    if (item != BottomSheetItem.ReturnToOnDeck) return
    val folderName = OnDeckApi.phoneFolderName(bookId) ?: return
    // Name missing API config up front, before the user confirms.
    _state.value = ReturnToOnDeckViewState(
      id = bookId,
      folderName = folderName,
      error = api.notConfiguredError(),
    )
  }

  internal fun onDismiss() {
    if (_state.value?.working == true) return
    _state.value = null
  }

  internal fun onConfirm() {
    val state = _state.value ?: return
    if (state.working) return
    _state.value = state.copy(working = true, error = null)
    scope.launch {
      try {
        // Fail closed: the server must confirm the move first. Only then
        // may the local folder be deleted. Any failure (missing config,
        // unreachable server, server error) leaves local files untouched
        // and is shown in the dialog instead of only logged.
        api.setOnPhone(state.folderName, false)
        playerController.pauseIfCurrentBook(state.id)
        mediaScanTrigger.hideUntilGone(state.id)
        _state.value = null
        onDeckViewModel.refresh()
      } catch (e: Exception) {
        Logger.e(e, "Failed to return ${state.folderName} to on-deck")
        _state.value = state.copy(
          working = false,
          error = e.message ?: e::class.java.simpleName,
        )
      }
    }
  }
}

data class ReturnToOnDeckViewState(
  val id: BookId,
  val folderName: String,
  val working: Boolean = false,
  val error: String? = null,
)
