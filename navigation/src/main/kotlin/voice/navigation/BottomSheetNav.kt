package voice.navigation

import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.runtime.compositionLocalOf
import androidx.navigation3.runtime.NavMetadataKey
import androidx.navigation3.runtime.metadata

object BottomSheetNav {
  object BottomSheetKey : NavMetadataKey<ModalBottomSheetProperties>

  object BottomSheetStyleKey : NavMetadataKey<BottomSheetStyle>

  fun bottomSheet(
    modalBottomSheetProperties: ModalBottomSheetProperties = ModalBottomSheetProperties(),
    style: BottomSheetStyle = BottomSheetStyle(),
  ) = metadata {
    put(BottomSheetKey, modalBottomSheetProperties)
    put(BottomSheetStyleKey, style)
  }
}

/**
 * Visual treatment of the nav-driven bottom sheet. Default is the standard
 * M3 sheet (drag handle, rounded corners); [BottomSheetStyle.fullBleed] makes
 * it cover the whole screen edge-to-edge like a regular screen — used by the
 * playback destination so the list behind stays composed and visible while
 * the sheet is dragged down.
 */
data class BottomSheetStyle(val fullBleed: Boolean = false)

/**
 * Provided by the bottom sheet scene while its sheet is composed. Calling it
 * plays the sheet's hide animation and then pops the entry. Falls back to a
 * plain back-stack pop when no sheet is present.
 */
val LocalBottomSheetRequestClose = compositionLocalOf<(() -> Unit)?> { null }
