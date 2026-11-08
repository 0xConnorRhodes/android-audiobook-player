package voice.core.playback

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.AppScope

/**
 * Process-lifetime "is audio actually playing" flag, updated by the session
 * side ([VoicePlayer] sees the real player callbacks) and read synchronously
 * by entry-point code that must decide before the first frame is drawn
 * (e.g. "icon launch while playing lands on the player").
 *
 * Lives in the app scope so the playback service and the UI share one
 * instance; `@Volatile` because entry points read it from the main thread
 * without synchronization around the player's callbacks.
 */
@Inject
@SingleIn(AppScope::class)
class PlaybackActive {
  @Volatile
  var isPlaying: Boolean = false
}
