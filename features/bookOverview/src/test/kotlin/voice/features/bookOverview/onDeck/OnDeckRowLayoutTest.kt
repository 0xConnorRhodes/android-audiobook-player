package voice.features.bookOverview.onDeck

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.sync.DownloadState
import voice.core.sync.DownloadStatus
import voice.core.sync.OnDeckBook
import kotlin.math.abs
import kotlin.test.assertTrue

/**
 * The On Deck row must give the title and author the full remaining
 * width in every download state, with exactly one trailing control
 * per state in the same slot. The downloaded state used to render a
 * "Downloaded" text label plus a "Delete local copy" text button
 * inline beside the title, squeezing the title column to a few
 * characters so the title wrapped letter by letter down the screen.
 * These tests render the row at a phone-width size in each state
 * and assert the bounds that defect broke: the title width and the
 * row height do not change between states, and the downloaded
 * control is a button in the same slot and at the same height as
 * the Download button. (Robolectric text metrics do not shrink the
 * headline slot the way a real font does, so the slot bounds
 * themselves are verified on the AVD pass; the state-invariance and
 * control bounds asserted here are the parts this suite can
 * measure, and both fail on the old downloaded-state layout.)
 */
@RunWith(AndroidJUnit4::class)
class OnDeckRowLayoutTest {

  @get:Rule
  val rule = createComposeRule()

  private val book = OnDeckBook(
    folderName = "Astral Prime",
    phoneName = "Astral Prime",
    title = "Astral Prime and the Extremely Long Story of the Ninth Fleet at Anchor",
    author = "Some Author With A Long Name",
    location = "server",
  )

  private data class Measured(
    val titleWidth: Float,
    val rowWidth: Float,
    val rowHeight: Float,
  )

  private var downloaded by mutableStateOf(false)
  private var downloadState by mutableStateOf<DownloadState?>(null)

  private fun setRowContent() {
    rule.setContent {
      MaterialTheme {
        Box(Modifier.width(360.dp)) {
          OnDeckRow(
            book = book,
            coverUrl = null,
            apiKey = "",
            downloadState = downloadState,
            downloaded = downloaded,
            onDownloadClick = {},
            onCancelClick = {},
            onToggleNext = {},
          )
        }
      }
    }
  }

  private fun measure(): Measured {
    rule.waitForIdle()
    val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
    val title = rule.onNodeWithText(book.title, useUnmergedTree = true)
      .fetchSemanticsNode().boundsInRoot
    return Measured(
      titleWidth = title.width,
      rowWidth = root.width,
      rowHeight = root.height,
    )
  }

  private fun nodeBounds(text: String): Rect {
    rule.waitForIdle()
    return rule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
  }

  @Test
  fun rowLayoutIsTheSameInEveryState() {
    setRowContent()
    val notDownloaded = measure()
    val downloadButton = nodeBounds("Download")
    downloadState = DownloadState(
      folderName = "Astral Prime",
      downloadedBytes = 50,
      totalBytes = 100,
      status = DownloadStatus.Downloading,
    )
    val downloading = measure()
    downloadState = null
    downloaded = true
    val downloadedMeasure = measure()
    val downloadedButton = nodeBounds("Downloaded")
    println(
      "OnDeckRowLayout measured: " +
        "notDownloaded(title=${notDownloaded.titleWidth}, row=${notDownloaded.rowWidth}x${notDownloaded.rowHeight}) " +
        "downloading(title=${downloading.titleWidth}, row=${downloading.rowWidth}x${downloading.rowHeight}) " +
        "downloaded(title=${downloadedMeasure.titleWidth}, row=${downloadedMeasure.rowWidth}x${downloadedMeasure.rowHeight}) " +
        "downloadButton=$downloadButton downloadedButton=$downloadedButton",
    )
    val states = listOf(
      "downloading" to downloading,
      "downloaded" to downloadedMeasure,
    )
    for ((name, measured) in states) {
      assertTrue(
        abs(measured.titleWidth - notDownloaded.titleWidth) <= 1f,
        "$name: title width ${measured.titleWidth} must match the not-downloaded width " +
          "${notDownloaded.titleWidth}; the title keeps the full remaining width in every state",
      )
    }
    // The downloading state adds the percentage line under its
    // progress row; every state stays within that much of the
    // not-downloaded height.
    val heightTolerancePx = 24f
    for ((name, measured) in states) {
      assertTrue(
        measured.rowHeight <= notDownloaded.rowHeight + heightTolerancePx,
        "$name: row height ${measured.rowHeight} must stay within the not-downloaded row height " +
          "${notDownloaded.rowHeight} plus $heightTolerancePx",
      )
    }
    assertTrue(
      abs(downloadedButton.height - downloadButton.height) <= 2f,
      "the Downloaded button height ${downloadedButton.height} must match the Download button " +
        "height ${downloadButton.height}",
    )
    assertTrue(
      abs(downloadedButton.right - downloadButton.right) <= 2f &&
        abs(downloadedButton.top - downloadButton.top) <= 2f,
      "the Downloaded button must sit in the same slot as the Download button: " +
        "download=$downloadButton downloaded=$downloadedButton",
    )
  }

  @Test
  fun downloadedStateIsOneDisabledDownloadedButtonWithNoDeleteAction() {
    downloaded = true
    setRowContent()
    val measured = measure()
    assertTrue(measured.titleWidth > 0f, "the row must render its title")
    rule.onNodeWithText("Downloaded").assertIsNotEnabled()
    rule.onNodeWithText("Delete local copy").assertDoesNotExist()
  }
}
