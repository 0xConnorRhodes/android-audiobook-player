package voice.features.bookOverview.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.GraphExtension
import voice.features.bookOverview.bottomSheet.BottomSheetViewModel
import voice.features.bookOverview.deleteBook.DeleteBookViewModel
import voice.features.bookOverview.editTitle.EditBookTitleViewModel
import voice.features.bookOverview.editAuthor.EditBookAuthorViewModel
import voice.features.bookOverview.fileCover.FileCoverViewModel
import voice.features.bookOverview.onDeck.OnDeckViewModel
import voice.features.bookOverview.overview.BookOverviewViewModel
import voice.features.bookOverview.returnToOnDeck.ReturnToOnDeckViewModel

abstract class BookOverviewScope private constructor()

@GraphExtension(scope = BookOverviewScope::class)
interface BookOverviewGraph {
  val bookOverviewViewModel: BookOverviewViewModel
  val editBookTitleViewModel: EditBookTitleViewModel
  val editBookAuthorViewModel: EditBookAuthorViewModel
  val bottomSheetViewModel: BottomSheetViewModel
  val deleteBookViewModel: DeleteBookViewModel
  val returnToOnDeckViewModel: ReturnToOnDeckViewModel
  val fileCoverViewModel: FileCoverViewModel
  val onDeckViewModel: OnDeckViewModel

  @GraphExtension.Factory
  @ContributesTo(AppScope::class)
  interface Factory {
    fun create(): BookOverviewGraph

    @ContributesTo(AppScope::class)
    interface Provider {
      val bookOverviewGraphProviderFactory: Factory
    }
  }
}
