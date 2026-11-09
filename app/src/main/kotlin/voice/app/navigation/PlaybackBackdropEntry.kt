package voice.app.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.navigation.Destination
import voice.navigation.NavEntryProvider

/**
 * Backdrop beneath a directly entered playback sheet
 * ([Destination.PlaybackBackdrop]): nothing but the theme background, so the
 * sheet pops over a seamless surface instead of the drawn library. The
 * dismiss paths swap it for [Destination.BookOverview] — see
 * `MainActivity.popOrReopenLibrary`.
 */
@ContributesTo(AppScope::class)
interface PlaybackBackdropProvider {

  @Provides
  @IntoSet
  fun playbackBackdropNavEntryProvider(): NavEntryProvider<*> =
    NavEntryProvider<Destination.PlaybackBackdrop> { _ ->
      NavEntry(Destination.PlaybackBackdrop) {
        Backdrop()
      }
    }
}

@Composable
private fun Backdrop() {
  Box(
    Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background),
  )
}
