package voice.features.playbackScreen

import android.content.res.Configuration.ORIENTATION_LANDSCAPE
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.common.rootGraphAs
import voice.core.data.BookId
import voice.core.ui.FullscreenMode
import voice.features.playbackScreen.clip.ClipDialogViewState
import voice.features.playbackScreen.clip.ClipViewEffect
import voice.features.playbackScreen.clip.ClipViewModel
import voice.features.playbackScreen.clip.ClipBookmarkPickerDialog
import voice.features.playbackScreen.clip.SaveClipDialog
import voice.features.playbackScreen.view.BookPlayView
import voice.features.sleepTimer.SleepTimerDialog
import voice.navigation.BottomSheetNav
import voice.navigation.BottomSheetStyle
import voice.navigation.Destination
import voice.navigation.LocalBottomSheetRequestClose
import voice.navigation.LocalBottomSheetSwipeDismissEnabled
import voice.navigation.NavEntryProvider
import voice.core.strings.R as StringsR

@Composable
fun BookPlayScreen(bookId: BookId) {
  val viewModel = retain(bookId.value) {
    rootGraphAs<BookPlayGraph>()
      .bookPlayViewModelFactory
      .create(bookId)
  }
  val clipViewModel = retain("clip-${bookId.value}") {
    rootGraphAs<BookPlayGraph>()
      .clipViewModelFactory
      .create(bookId)
  }
  val snackbarHostState = remember { SnackbarHostState() }
  val dialogState = viewModel.dialogState.value
  val clipDialogState = clipViewModel.dialogState.value
  val viewState = viewModel.viewState()
    ?: return
  val bookmarkAddedMessage = stringResource(StringsR.string.bookmark_added_snackbar)
  val batteryOptimizationMessage = stringResource(StringsR.string.playback_battery_optimization_rationale)
  val batteryOptimizationAction = stringResource(StringsR.string.playback_battery_optimization_action)
  val clipSavedMessage = stringResource(StringsR.string.clip_saved_snackbar)
  val clipSaveFailedMessage = stringResource(StringsR.string.clip_save_failed_snackbar)
  LaunchedEffect(viewModel) {
    viewModel.viewEffects.collect { viewEffect ->
      when (viewEffect) {
        BookPlayViewEffect.BookmarkAdded -> {
          snackbarHostState.showSnackbar(message = bookmarkAddedMessage)
        }
        BookPlayViewEffect.RequestIgnoreBatteryOptimization -> {
          val result = snackbarHostState.showSnackbar(
            message = batteryOptimizationMessage,
            duration = SnackbarDuration.Long,
            actionLabel = batteryOptimizationAction,
          )
          if (result == SnackbarResult.ActionPerformed) {
            viewModel.onBatteryOptimizationRequested()
          }
        }
      }
    }
  }
  LaunchedEffect(clipViewModel) {
    clipViewModel.viewEffects.collect { viewEffect ->
      when (viewEffect) {
        ClipViewEffect.Saved -> snackbarHostState.showSnackbar(message = clipSavedMessage)
        is ClipViewEffect.SaveFailed -> {
          val reason = viewEffect.reason
          val message = if (reason == null) {
            clipSaveFailedMessage
          } else {
            "$clipSaveFailedMessage ($reason)"
          }
          snackbarHostState.showSnackbar(message = message)
        }
      }
    }
  }
  DisposableEffect(clipViewModel) {
    onDispose { clipViewModel.onScreenDisposed() }
  }
  val clipModeOpen = clipViewModel.clipState.value != null
  val swipeDismissEnabled = LocalBottomSheetSwipeDismissEnabled.current
  DisposableEffect(clipModeOpen) {
    // An in-progress clip selection must survive accidental swipe-downs on
    // the sheet, so swipe-dismiss is rejected while the clip panel is open.
    swipeDismissEnabled.value = !clipModeOpen
    onDispose { swipeDismissEnabled.value = true }
  }
  // The back gesture mirrors the × button: while the clip panel is open it
  // closes just the panel; only when it is closed does back dismiss the
  // whole playback sheet. Without this, back would throw away the panel's
  // in-progress selection by popping the sheet.
  BackHandler(enabled = clipModeOpen) {
    clipViewModel.close()
  }
  val fullscreenMode = remember { rootGraphAs<BookPlayGraph>().fullscreenMode }
  val requestClose = LocalBottomSheetRequestClose.current
  BookPlayView(
    viewState,
    bookId = bookId,
    onPlayClick = viewModel::playPause,
    onFastForwardClick = viewModel::fastForward,
    onRewindClick = viewModel::rewind,
    onSeek = viewModel::seekTo,
    onBookmarkClick = viewModel::onBookmarkClick,
    onBookmarkLongClick = viewModel::onBookmarkLongClick,
    onClipClick = clipViewModel::toggleClipMode,
    clipViewState = clipViewModel.clipState.value,
    onSetClipStartFromCurrent = clipViewModel::setStartFromCurrentPosition,
    onSetClipEndFromCurrent = clipViewModel::setEndFromCurrentPosition,
    onAdjustClipStart = clipViewModel::adjustStart,
    onAdjustClipEnd = clipViewModel::adjustEnd,
    onOpenClipStartBookmarkPicker = clipViewModel::openStartBookmarkPicker,
    onOpenClipEndBookmarkPicker = clipViewModel::openEndBookmarkPicker,
    onClipPreview = clipViewModel::preview,
    onClipStopPreview = clipViewModel::stopPreview,
    onClipPreviewSpeedSelected = clipViewModel::setPreviewSpeed,
    onClipSave = clipViewModel::openSaveDialog,
    onClipClose = clipViewModel::close,
    onSkipSilenceClick = viewModel::toggleSkipSilence,
    onSkipSilenceTuningChange = viewModel::setSkipSilenceTuning,
    onSleepTimerClick = viewModel::toggleSleepTimer,
    seekHistoryItems = viewModel.seekHistoryMenu.value,
    onSeekHistoryClick = viewModel::onSeekHistoryClick,
    onSeekHistoryEntrySelected = viewModel::onSeekHistorySelected,
    onSeekHistoryDismiss = viewModel::dismissSeekHistoryMenu,
    onVolumeAdjustClick = viewModel::onVolumeGainIconClick,
    onToggleFullscreenClick = fullscreenMode::toggle,
    onSpeedChange = viewModel::onPlaybackSpeedChanged,
    onCloseClick = {
      when {
        // Don't throw away an in-progress clip selection: the first × press
        // closes the clip panel; only then does the sheet slide down.
        clipModeOpen -> clipViewModel.close()
        // Inside the sheet: play the slide-down animation, then pop. Outside
        // (e.g. previews): plain back-stack pop.
        requestClose != null -> requestClose()
        else -> viewModel.onCloseClick()
      }
    },
    onSkipToNext = viewModel::next,
    onSkipToPrevious = viewModel::previous,
    onCurrentChapterClick = viewModel::onCurrentChapterClick,
    useLandscapeLayout = LocalConfiguration.current.orientation == ORIENTATION_LANDSCAPE,
    snackbarHostState = snackbarHostState,
  )
  if (dialogState != null) {
    when (dialogState) {
      is BookPlayDialogViewState.VolumeGainDialog -> {
        VolumeGainDialog(dialogState, viewModel)
      }
      is BookPlayDialogViewState.SelectChapterDialog -> {
        SelectChapterDialog(dialogState, viewModel)
      }
      is BookPlayDialogViewState.SleepTimer -> {
        SleepTimerDialog(
          viewState = dialogState.viewState,
          onDismiss = viewModel::dismissDialog,
          onIncrementSleepTime = viewModel::incrementSleepTime,
          onDecrementSleepTime = viewModel::decrementSleepTime,
          onAcceptSleepTime = viewModel::onAcceptSleepTime,
          onAcceptSleepAtEndOfChapter = viewModel::onAcceptSleepAtEndOfChapter,
        )
      }
    }
  }
  when (clipDialogState) {
    ClipDialogViewState.None -> Unit
    is ClipDialogViewState.PickBookmark -> {
      ClipBookmarkPickerDialog(
        dialogState = clipDialogState,
        onPick = clipViewModel::setFromBookmark,
        onDismiss = clipViewModel::dismissDialog,
      )
    }
    is ClipDialogViewState.Save -> {
      SaveClipDialog(
        dialogState = clipDialogState,
        onSave = clipViewModel::saveClip,
        onDismiss = clipViewModel::dismissDialog,
      )
    }
  }
  val remotePositionPrompt by viewModel.remotePositionPrompt.collectAsState()
  remotePositionPrompt?.let {
    RemotePositionDialog(it, viewModel::respondRemotePosition)
  }
}

@ContributesTo(AppScope::class)
interface BookPlayGraph {
  val bookPlayViewModelFactory: BookPlayViewModel.Factory
  val clipViewModelFactory: ClipViewModel.Factory
  val fullscreenMode: FullscreenMode
}

@ContributesTo(AppScope::class)
interface BookPlayProvider {

  @Provides
  @IntoSet
  fun bookPlayNavEntryProvider(): NavEntryProvider<*> = NavEntryProvider<Destination.Playback> { key ->
    NavEntry(
      key,
      // Full-bleed sheet so the book list behind stays composed and visible
      // while the player is dragged down to dismiss. Direct entry (notification/
      // widget/relaunch while playing) arrives with the library OUT of the
      // stack and is born expanded: the sheet dialog pops over the plain
      // window background — nothing but the player is ever drawn, so there
      // is no list-then-pop-in flicker, and swipe-down/X keep working.
      metadata = BottomSheetNav.bottomSheet(
        style = BottomSheetStyle(fullBleed = true, openExpanded = key.directEntry),
      ),
    ) {
      BookPlayScreen(bookId = key.bookId)
    }
  }
}
