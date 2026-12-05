package voice.core.playback.session

import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import voice.core.logging.api.Logger
import voice.core.playback.player.VoicePlayer

/**
 * The player handed to the media session (the app itself keeps using
 * [VoicePlayer] directly). It presents the session with a timeline that
 * has one virtual sentinel window on each side of the book's chapters.
 *
 * Why: the Wear OS companion does NOT enable the media card's forward /
 * back arrows from the advertised command set or the legacy
 * PlaybackState actions. It recomputes next/previous availability from
 * timeline facts over the bridged session state (the legacy queue and
 * the active queue item): next exists iff the active item is not the
 * last queue item, previous iff it is not the first. A single-file book
 * (queue size 1, active item 0) or the last chapter of any book
 * therefore greys out the forward arrow even though
 * [VoicePlayer.seekToNextMediaItem] would happily do its clamped 30 s
 * seek. That is the v72 failure Connor photographed: skip back worked
 * (the position-seek path), skip forward was greyed out. The podcasts
 * app proved the same mechanism live off the watch and fixed it with
 * sentinel windows in its session timeline; this is the audiobooks
 * version, kept virtual so the real playlist, chapter indexing and
 * position bookkeeping in [VoicePlayer] never see the sentinels.
 *
 * The sentinel items must carry a real, playable URI (a bundled silent
 * wav, res/raw/wear_sentinel): the companion's bridging path builds
 * media sources from the session's playlist items, and a URI-less item
 * makes that fail (NullPointerException in Media3's
 * DefaultMediaSourceFactory), collapsing the bridged timeline back to
 * the real chapters. v75 shipped URI-less sentinels: every
 * controller-side fact (queue size 3, active index 1, hasNext, all
 * four seek commands) said forward exists, yet the watch still greyed
 * it. With the URI set, a plain ExoPlayer fed the controller's
 * playlist prepares all three windows and natively reports next.
 *
 * The sentinel items must also resolve through the media library
 * (MediaItemProvider.item answers their media ids with the same
 * items): a consumer that resolves the timeline's items through the
 * library drops unresolvable ones, and a bridged timeline that loses
 * the sentinels collapses back to the real chapters alone (one window
 * for a single-file book), greying the forward arrow again.
 *
 * The sentinels are never played by this app: they exist only in the
 * timeline this wrapper reports. Indices are shifted by one for controllers
 * (current index, timeline windows/periods), and the index-taking
 * seeks translate controller indices back to real chapter indices,
 * clamped, so a controller seek aimed at a sentinel lands at the
 * nearest real chapter start instead of failing.
 */
class WearSessionPlayer(
  player: Player,
  private val sentinelUri: String,
) : ForwardingPlayer(player) {

  // Listeners registered on the wrapped player receive the REAL
  // timeline in onTimelineChanged, but this wrapper reports shifted
  // indices (current index + 1). Media3's MediaSessionImpl combines
  // the event timeline with createSessionPositionInfo() (shifted) and
  // PlayerInfo.build() rejects index >= timeline.windowCount: with a
  // 1-chapter book, index 1 against the real 1-window timeline threw
  // IllegalStateException inside setMediaItems, the session operation
  // failed, and playback never started (caught live on the emulator:
  // session stuck at state NONE). So listeners added here are proxied
  // and the timeline / PositionInfo arguments are translated into
  // sentinel space before they reach the real listener.
  private val translatedListeners = mutableMapOf<Player.Listener, Player.Listener>()

  override fun addListener(listener: Player.Listener) {
    super.addListener(translatedListeners.getOrPut(listener) { translatingProxy(listener) })
  }

  override fun removeListener(listener: Player.Listener) {
    translatedListeners.remove(listener)?.let { super.removeListener(it) }
  }

  private fun translatingProxy(listener: Player.Listener): Player.Listener {
    val handler = java.lang.reflect.InvocationHandler { proxy, method, args ->
      val translatedArgs = args?.copyOf() ?: arrayOf()
      when (method.name) {
        "onTimelineChanged" -> {
          translatedArgs[0] = SentinelTimeline(translatedArgs[0] as Timeline, sentinelUri)
        }
        "onPositionDiscontinuity" -> {
          // Two overloads share this name: the deprecated (int) one and
          // the (PositionInfo, PositionInfo, int) one. Only translate
          // the latter; casting the int reason crashed the app on the
          // first seek (ClassCastException, caught live in the e2e).
          (translatedArgs.getOrNull(0) as? Player.PositionInfo)?.let {
            translatedArgs[0] = translatePositionInfo(it)
          }
          (translatedArgs.getOrNull(1) as? Player.PositionInfo)?.let {
            translatedArgs[1] = translatePositionInfo(it)
          }
        }
        "equals" -> return@InvocationHandler proxy === translatedArgs.getOrNull(0)
        "hashCode" -> return@InvocationHandler System.identityHashCode(proxy)
      }
      try {
        method.invoke(listener, *translatedArgs)
      } catch (e: java.lang.reflect.InvocationTargetException) {
        throw e.targetException
      }
    }
    return java.lang.reflect.Proxy.newProxyInstance(
      Player.Listener::class.java.classLoader,
      arrayOf(Player.Listener::class.java),
      handler,
    ) as Player.Listener
  }

  private fun translatePositionInfo(info: Player.PositionInfo): Player.PositionInfo {
    if (super.getCurrentTimeline().isEmpty) return info
    return Player.PositionInfo(
      info.windowUid,
      info.mediaItemIndex + 1,
      info.mediaItem,
      info.periodUid,
      info.periodIndex + 1,
      info.positionMs,
      info.contentPositionMs,
      info.adGroupIndex,
      info.adIndexInAdGroup,
    )
  }

  override fun getCurrentTimeline(): Timeline {
    val timeline = SentinelTimeline(super.getCurrentTimeline(), sentinelUri)
    maybeLogWearState(timeline)
    return timeline
  }

  // One debug line per distinct session-timeline shape, so the e2e (and
  // logcat diagnosis) can assert the exact facts the Wear companion's
  // bridging recompute consumes: the advertised seek commands, the
  // native next/previous window indices over this timeline, and that
  // the sentinel items carry a playable URI. v75 shipped URI-less
  // sentinel items: every controller-side fact above looked right, but
  // a plain ExoPlayer cannot even build media sources for a URI-less
  // item (NullPointerException in DefaultMediaSourceFactory), so the
  // companion's bridged timeline lost the after-sentinel and the watch
  // greyed forward. The sentinel URI points at a bundled silent wav
  // (res/raw/wear_sentinel), the podcasts app's proven shape.
  @Volatile
  private var lastLoggedWearState: String? = null

  private fun maybeLogWearState(timeline: Timeline) {
    if (timeline.isEmpty) return
    val current = getCurrentMediaItemIndex()
    val commands = availableCommands
    val signature =
      "${timeline.windowCount}/$current/${timeline.getNextWindowIndex(current, Player.REPEAT_MODE_OFF, false)}"
    if (signature == lastLoggedWearState) return
    lastLoggedWearState = signature
    Logger.d(
      "WearSession: windows=${timeline.windowCount} current=$current " +
        "nativeNext=${timeline.getNextWindowIndex(current, Player.REPEAT_MODE_OFF, false) != C.INDEX_UNSET} " +
        "nativePrev=${timeline.getPreviousWindowIndex(current, Player.REPEAT_MODE_OFF, false) != C.INDEX_UNSET} " +
        "hasNext=${hasNextMediaItem()} hasPrev=${hasPreviousMediaItem()} " +
        "cmdNext=${commands.contains(Player.COMMAND_SEEK_TO_NEXT)} " +
        "cmdNextItem=${commands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)} " +
        "cmdPrev=${commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS)} " +
        "cmdPrevItem=${commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)} " +
        "sentinelUri=${timeline.getWindow(0, Timeline.Window()).mediaItem.localConfiguration?.uri != null}",
    )
  }

  override fun getCurrentMediaItemIndex(): Int {
    val real = super.getCurrentMediaItemIndex()
    return if (super.getCurrentTimeline().isEmpty) real else real + 1
  }

  override fun getMediaItemAt(index: Int): MediaItem {
    // ForwardingPlayer delegates this to the wrapped player (real
    // indices); the session surface must answer in shifted indices.
    return currentTimeline.getWindow(index, Timeline.Window()).mediaItem
  }

  override fun getCurrentPeriodIndex(): Int {
    val real = super.getCurrentPeriodIndex()
    return if (super.getCurrentTimeline().isEmpty) real else real + 1
  }

  override fun seekTo(
    mediaItemIndex: Int,
    positionMs: Long,
  ) {
    super.seekTo(translateIndex(mediaItemIndex), positionMs)
  }

  override fun seekToDefaultPosition(mediaItemIndex: Int) {
    super.seekToDefaultPosition(translateIndex(mediaItemIndex))
  }

  private fun translateIndex(sessionIndex: Int): Int {
    val count = super.getCurrentTimeline().windowCount
    if (count == 0) return sessionIndex
    return (sessionIndex - 1).coerceIn(0, count - 1)
  }
}

internal const val SENTINEL_BEFORE_ID = "voice.wear.sentinel.before"
internal const val SENTINEL_AFTER_ID = "voice.wear.sentinel.after"
private const val SENTINEL_DURATION_US = 30 * C.MICROS_PER_SECOND

internal fun wearSentinelUri(packageName: String): String {
  return "android.resource://$packageName/raw/wear_sentinel"
}

internal fun sentinelItem(
  mediaId: String,
  uri: String,
): MediaItem {
  return MediaItem.Builder()
    .setMediaId(mediaId)
    .setUri(uri)
    .setMediaMetadata(MediaMetadata.Builder().setTitle("").build())
    .build()
}

/**
 * [real] with a sentinel window prepended and appended, when the real
 * timeline is non-empty and has one period per window (true for the
 * chapter-file playlists this app plays). Anything else is passed
 * through unchanged.
 */
private class SentinelTimeline(
  private val real: Timeline,
  private val sentinelUri: String,
) : Timeline() {

  private val wrapped: Boolean =
    !real.isEmpty && real.windowCount == real.periodCount

  override fun getWindowCount(): Int {
    return if (wrapped) real.windowCount + 2 else real.windowCount
  }

  override fun getPeriodCount(): Int {
    return if (wrapped) real.periodCount + 2 else real.periodCount
  }

  private fun isSentinel(index: Int, count: Int): Boolean {
    return wrapped && (index == 0 || index == count - 1)
  }

  override fun getWindow(
    windowIndex: Int,
    window: Window,
    defaultPositionProjectionUs: Long,
  ): Window {
    if (!wrapped) return real.getWindow(windowIndex, window, defaultPositionProjectionUs)
    if (isSentinel(windowIndex, windowCount)) {
      val isBefore = windowIndex == 0
      val id = if (isBefore) SENTINEL_BEFORE_ID else SENTINEL_AFTER_ID
      // Start from a real window and override the fields the session /
      // companion read (Window.set is a Java method with a long,
      // version-specific parameter list; field writes are stable).
      real.getWindow(0, window, defaultPositionProjectionUs)
      window.uid = id
      window.mediaItem = sentinelItem(id, sentinelUri)
      window.firstPeriodIndex = windowIndex
      window.lastPeriodIndex = windowIndex
      window.durationUs = SENTINEL_DURATION_US
      window.isSeekable = true
      window.isDynamic = false
      window.defaultPositionUs = 0L
      window.positionInFirstPeriodUs = 0L
      return window
    }
    val result = real.getWindow(windowIndex - 1, window, defaultPositionProjectionUs)
    result.firstPeriodIndex += 1
    result.lastPeriodIndex += 1
    return result
  }

  override fun getPeriod(
    periodIndex: Int,
    period: Period,
    setIds: Boolean,
  ): Period {
    if (!wrapped) return real.getPeriod(periodIndex, period, setIds)
    if (isSentinel(periodIndex, periodCount)) {
      val isBefore = periodIndex == 0
      return period.set(
        periodIndex.toLong(),
        if (isBefore) SENTINEL_BEFORE_ID else SENTINEL_AFTER_ID,
        periodIndex,
        SENTINEL_DURATION_US,
        0L,
      )
    }
    val result = real.getPeriod(periodIndex - 1, period, setIds)
    result.windowIndex += 1
    return result
  }

  override fun getIndexOfPeriod(uid: Any): Int {
    if (wrapped && uid == SENTINEL_BEFORE_ID) return 0
    if (wrapped && uid == SENTINEL_AFTER_ID) return periodCount - 1
    val realIndex = real.getIndexOfPeriod(uid)
    return if (!wrapped || realIndex == C.INDEX_UNSET) realIndex else realIndex + 1
  }

  override fun getUidOfPeriod(periodIndex: Int): Any {
    if (!wrapped) return real.getUidOfPeriod(periodIndex)
    if (periodIndex == 0) return SENTINEL_BEFORE_ID
    if (periodIndex == periodCount - 1) return SENTINEL_AFTER_ID
    return real.getUidOfPeriod(periodIndex - 1)
  }
}
