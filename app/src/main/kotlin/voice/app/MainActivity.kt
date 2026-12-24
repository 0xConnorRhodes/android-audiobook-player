package voice.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.datastore.core.DataStore
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.scene.DialogSceneStrategy
import androidx.navigation3.ui.NavDisplay
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import voice.app.navigation.BottomSheetSceneStrategy
import voice.app.navigation.NavEntryResolver
import voice.app.navigation.StartDestinationProvider
import voice.core.analytics.api.Analytics
import voice.core.common.rootGraphAs
import voice.core.data.ThemeColorScheme
import voice.core.data.ThemeMode
import voice.core.data.store.PlayerDismissSwipeDistanceStore
import voice.core.data.store.ThemeColorSchemeStore
import voice.core.data.store.ThemeModeStore
import voice.core.logging.api.Logger
import voice.core.scanner.MediaScanTrigger
import voice.core.ui.FullscreenMode
import voice.core.ui.LocalSharedTransitionScope
import voice.core.ui.VoiceTheme
import voice.features.review.ReviewFeature
import voice.navigation.Destination
import voice.navigation.NavigationCommand
import voice.navigation.Navigator

@ContributesTo(AppScope::class)
interface MainActivityGraph {
  fun inject(activity: MainActivity)
}

class MainActivity : AppCompatActivity() {

  @Inject
  private lateinit var navigator: Navigator

  @Inject
  lateinit var navEntryResolver: NavEntryResolver

  @Inject
  private lateinit var startDestinationProvider: StartDestinationProvider

  @Inject
  private lateinit var analytics: Analytics

  @Inject
  @ThemeModeStore
  private lateinit var themeModeStore: DataStore<ThemeMode>

  @Inject
  @ThemeColorSchemeStore
  private lateinit var themeColorSchemeStore: DataStore<ThemeColorScheme>

  @Inject
  @PlayerDismissSwipeDistanceStore
  private lateinit var playerDismissSwipeDistanceStore: DataStore<Int>

  @Inject
  private lateinit var fullscreenMode: FullscreenMode

  @Inject
  private lateinit var mediaScanTrigger: MediaScanTrigger

  private val requestPermissionLauncher: ActivityResultLauncher<String> =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        mediaScanTrigger.scan(restartIfScanning = true)
      }
      // With either grant settled, ask for the missing piece: the
      // download notification is invisible without POST_NOTIFICATIONS
      // on API 33+, and the storage grant is what unlocks the scan.
      requestNotificationPermissionIfNeeded()
    }

  private val requestNotificationPermissionLauncher: ActivityResultLauncher<String> =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

  @OptIn(ExperimentalSharedTransitionApi::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    rootGraphAs<MainActivityGraph>().inject(this)
    super.onCreate(savedInstanceState)

    enableEdgeToEdge()
    // A recreated activity (e.g. the notification's CLEAR_TOP intent hitting a
    // live task) restores the saved back stack instead of using the intent's
    // start destination. Compute the re-anchor target once so the composition
    // can correct the restored stack before the first frame.
    val goToBookAnchor = if (
      savedInstanceState != null &&
      intent.getBooleanExtra(NI_GO_TO_BOOK, false)
    ) {
      startDestinationProvider.goToCurrentBook()
    } else {
      null
    }
    requestStoragePermissionIfNeeded()

    setContent {
      @Suppress("UNCHECKED_CAST")
      val backStack = rememberNavBackStack(*startDestinationProvider(intent).toTypedArray()) as MutableList<Destination.Compose>
      // A recreated activity restores the saved back stack and ignores the
      // launch intent, so a notification tap could otherwise land wherever
      // the user left off (or nowhere near playback at all). When the intent
      // asks for the current book, re-anchor the restored stack once, before
      // the first frame renders.
      remember {
        if (goToBookAnchor != null && backStack != goToBookAnchor) {
          backStack.clear()
          backStack.addAll(goToBookAnchor)
        }
      }
      LaunchedEffect(backStack.last()) {
        analytics.screenView(backStack.last().trackingName)
      }
      val themeMode = themeModeStore.data.collectAsState(initial = null).value
        ?: return@setContent
      val themeColorScheme = themeColorSchemeStore.data.collectAsState(initial = null).value
        ?: return@setContent
      VoiceTheme(
        themeMode = themeMode,
        themeColorScheme = themeColorScheme,
      ) {
        val fullscreen by fullscreenMode.fullscreen.collectAsState()
        val swipeDownDismissDp = playerDismissSwipeDistanceStore.data
          .collectAsState(initial = 150).value
        val fullscreenView = LocalView.current
        DisposableEffect(fullscreenView, fullscreen) {
          val insetsController = WindowCompat.getInsetsController(window, fullscreenView)
          insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
          if (fullscreen) {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
          } else {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
          }
          onDispose {}
        }
        val popOrReopenLibrary = {
          if (backStack.size > 1) {
            backStack.removeLastOrNull()
          } else if (backStack.lastOrNull() is Destination.Playback) {
            // Direct entry starts on the player over its bare backdrop — the
            // library is not in the stack, so a pop would empty it (and close
            // the app). Reopen the library instead.
            backStack.clear()
            backStack.add(Destination.BookOverview)
          }
          // A dismissed direct-entry player leaves its backdrop behind; the
          // backdrop is never a page on its own — show the library.
          if (backStack.lastOrNull() is Destination.PlaybackBackdrop) {
            backStack.clear()
            backStack.add(Destination.BookOverview)
          }
          Unit
        }

        val bottomSheetStrategy = remember(swipeDownDismissDp) {
          BottomSheetSceneStrategy<Destination.Compose>(fullscreenMode, swipeDownDismissDp)
        }
        val dialogStrategy = remember { DialogSceneStrategy<Destination.Compose>() }
        val density = LocalDensity.current

        SharedTransitionLayout {
          CompositionLocalProvider(LocalSharedTransitionScope provides this) {
            NavDisplay(
              backStack = backStack,
              sceneStrategies = listOf(bottomSheetStrategy, dialogStrategy),
              sharedTransitionScope = this,
              transitionSpec = {
                if (initialState.isBottomSheet() || targetState.isBottomSheet()) {
                  // The sheet animates itself (slide up on open); animating
                  // the scene swap on top would double the motion.
                  EnterTransition.None togetherWith ExitTransition.None
                } else {
                  SharedXAxisEnterTransition(density) togetherWith SharedXAxisExitTransition(density)
                }
              },
              popTransitionSpec = {
                if (initialState.isBottomSheet() || targetState.isBottomSheet()) {
                  // Closing plays the sheet's own slide-down; the swap is
                  // instant and the scene behind was composed all along.
                  EnterTransition.None togetherWith ExitTransition.None
                } else {
                  SharedZAxisEnterTransition togetherWith SharedZAxisExitTransition
                }
              },
              predictivePopTransitionSpec = {
                if (initialState.isBottomSheet() || targetState.isBottomSheet()) {
                  EnterTransition.None togetherWith ExitTransition.None
                } else {
                  SharedZAxisEnterTransition togetherWith SharedZAxisExitTransition
                }
              },
              onBack = popOrReopenLibrary,
              entryProvider = { key ->
                navEntryResolver.create(key)
              },
            )
          }
        }

        LaunchedEffect(navigator) {
          navigator.navigationCommands.collect { command ->
            when (command) {
              is NavigationCommand.GoTo -> {
                when (val destination = command.destination) {
                  is Destination.Compose -> {
                    backStack += destination
                  }
                  is Destination.Activity -> {
                    startActivity(destination.intent)
                  }
                  Destination.BatteryOptimization -> {
                    toBatteryOptimizations()
                  }
                  is Destination.Website -> {
                    try {
                      startActivity(Intent(Intent.ACTION_VIEW, destination.url.toUri()))
                    } catch (exception: ActivityNotFoundException) {
                      Logger.w(exception)
                    }
                  }
                }
              }
              NavigationCommand.GoBack -> popOrReopenLibrary()
              is NavigationCommand.SetRoot -> {
                backStack.clear()
                backStack.add(command.root)
              }
            }
          }
        }

        ReviewFeature()
      }
    }
  }

  private fun requestStoragePermissionIfNeeded() {
    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      Manifest.permission.READ_MEDIA_AUDIO
    } else {
      Manifest.permission.READ_EXTERNAL_STORAGE
    }
    if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
      requestPermissionLauncher.launch(permission)
    } else {
      requestNotificationPermissionIfNeeded()
    }
  }

  /**
   * The download progress notification exists since v97, but without
   * this runtime grant Android 13+ silently drops every notification
   * the app posts, so a running or failing download was visible only
   * inside the app. Asks once per install; repeated denials make the
   * system auto-deny, which the empty callback accepts quietly.
   */
  private fun requestNotificationPermissionIfNeeded() {
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
      PackageManager.PERMISSION_GRANTED
    ) {
      requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
  }

  private fun toBatteryOptimizations() {
    val intent = Intent()
      .apply {
        @Suppress("BatteryLife")
        action = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
        data = "package:$packageName".toUri()
      }
    try {
      startActivity(intent)
    } catch (e: ActivityNotFoundException) {
      Logger.w(e, "Can't request ignoring battery optimizations")
    }
  }

  companion object {

    const val NI_GO_TO_BOOK = "niGotoBook"

    fun goToBookIntent(context: Context) = Intent(context, MainActivity::class.java).apply {
      putExtra(NI_GO_TO_BOOK, true)
      flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
    }
  }
}
