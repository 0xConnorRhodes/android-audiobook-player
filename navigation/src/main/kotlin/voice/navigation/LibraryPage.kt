package voice.navigation

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LibraryPage {
  OnPhone,
  OnDeck,
}

@SingleIn(AppScope::class)
@Inject
class LibraryPageController {
  private val _page = MutableStateFlow(LibraryPage.OnPhone)
  val page: StateFlow<LibraryPage> = _page.asStateFlow()

  fun setPage(page: LibraryPage) {
    _page.value = page
  }
}

@ContributesTo(AppScope::class)
interface LibraryPageGraph {
  val libraryPageController: LibraryPageController
}
