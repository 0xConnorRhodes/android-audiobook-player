package voice.features.playbackScreen

import android.app.Activity
import android.content.Context
import android.content.res.Configuration.ORIENTATION_LANDSCAPE
import android.view.ContextThemeWrapper
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.common.rootGraphAs
import voice.core.data.BookId
import voice.features.playbackScreen.clip.ClipDialogViewState
import voice.features.playbackScreen.clip.ClipViewEffect
import voice.features.playbackScreen.clip.ClipViewModel
import voice.features.playbackScreen.clip.ClipBookmarkPickerDialog
import voice.features.playbackScreen.clip.SaveClipDialog
import voice.features.playbackScreen.view.BookPlayView
import voice.features.sleepTimer.SleepTimerDialog
import voice.navigation.Destination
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
        ClipViewEffect.SaveFailed -> snackbarHostState.showSnackbar(message = clipSaveFailedMessage)
      }
    }
  }
  DisposableEffect(clipViewModel) {
    onDispose { clipViewModel.onScreenDisposed() }
  }
  var fullscreen by remember { mutableStateOf(false) }
  val view = LocalView.current
  DisposableEffect(view, fullscreen) {
    val window = view.context.findActivity()?.window
    if (window != null) {
      val insetsController = WindowCompat.getInsetsController(window, view)
      insetsController.systemBarsBehavior =
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      if (fullscreen) {
        insetsController.hide(WindowInsetsCompat.Type.systemBars())
      } else {
        insetsController.show(WindowInsetsCompat.Type.systemBars())
      }
    }
    onDispose {}
  }
  // Bring the system bars back when leaving the player.
  DisposableEffect(view) {
    onDispose {
      val window = view.context.findActivity()?.window ?: return@onDispose
      WindowCompat.getInsetsController(window, view)
        .show(WindowInsetsCompat.Type.systemBars())
    }
  }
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
    onSleepTimerClick = viewModel::toggleSleepTimer,
    onVolumeAdjustClick = viewModel::onVolumeGainIconClick,
    onToggleFullscreenClick = { fullscreen = !fullscreen },
    onSpeedChange = viewModel::onPlaybackSpeedChanged,
    onCloseClick = viewModel::onCloseClick,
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
}

private fun Context.findActivity(): Activity? {
  return when (this) {
    is Activity -> this
    is ContextThemeWrapper -> this.baseContext.findActivity()
    else -> null
  }
}

@ContributesTo(AppScope::class)
interface BookPlayProvider {

  @Provides
  @IntoSet
  fun bookPlayNavEntryProvider(): NavEntryProvider<*> = NavEntryProvider<Destination.Playback> { key ->
    NavEntry(key) {
      BookPlayScreen(bookId = key.bookId)
    }
  }
}
