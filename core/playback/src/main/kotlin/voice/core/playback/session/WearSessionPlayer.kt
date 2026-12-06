package voice.core.playback.session

import android.net.Uri
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player

/**
 * The player the media session is built on.
 *
 * The Wear OS media card enables its skip arrows from the Wear companion's
 * own recompute over the bridged timeline, and that recompute only credits
 * REAL playlist windows. Sentinel windows fabricated by a [androidx.media3.common.Timeline]
 * subclass around the chapters (the v75 to v77 approach) are dropped by the
 * recompute, so the bridged timeline collapsed to the current chapter and
 * skip-forward greyed out even though every phone-side surface (media3
 * controller, legacy queue) showed a neighbour on both sides. See
 * `learnings/wear-sentinel-windows-must-be-real-playlist-items.md`.
 *
 * The sentinels are therefore real items in the playlist itself:
 * [MediaItemProvider.playbackItems] builds
 * `[before-sentinel, chapters..., after-sentinel]`, and [voice.core.playback.player.VoicePlayer]
 * plays that list, translating between chapter space and playlist space
 * internally. This wrapper no longer fabricates anything; it only keeps
 * controller seeks from landing on a sentinel window (a seek to a sentinel
 * clamps to the nearest chapter) and delegates everything else, including
 * VoicePlayer's fixed 30 second Wear seeks and its always-available seek
 * commands.
 */
class WearSessionPlayer(
  player: Player,
) : ForwardingPlayer(player) {

  override fun seekTo(
    mediaItemIndex: Int,
    positionMs: Long,
  ) {
    super.seekTo(clampToChapter(mediaItemIndex), positionMs)
  }

  override fun seekToDefaultPosition(mediaItemIndex: Int) {
    super.seekToDefaultPosition(clampToChapter(mediaItemIndex))
  }

  // Playlist indices 0 and mediaItemCount - 1 are the sentinel items, not
  // chapters. With no book loaded (fewer than 3 items) there is nothing to
  // clamp.
  private fun clampToChapter(mediaItemIndex: Int): Int {
    val count = mediaItemCount
    if (count < 3) return mediaItemIndex
    return mediaItemIndex.coerceIn(1, count - 2)
  }
}

internal const val SENTINEL_BEFORE_ID = "voice.wear.sentinel.before"
internal const val SENTINEL_AFTER_ID = "voice.wear.sentinel.after"

private const val SENTINEL_RESOURCE_PATH = "wear_sentinel"

/**
 * The one sentinel item shape, used for the playlist entries and for
 * library resolution alike: a sentinel that resolves differently from the
 * playlist item (or not at all) makes the Wear companion drop the window
 * from the bridged timeline. The URI points at a bundled 250 ms silent wav
 * (raw resource) so the item is a real, preparable media source; the
 * browsable/playable flags are the ones Media3's library layer requires
 * of items returned through `onGetItem`.
 */
internal fun sentinelItem(
  id: String,
  uri: Uri,
): MediaItem {
  return MediaItem.Builder()
    .setMediaId(id)
    .setUri(uri)
    .setMediaMetadata(
      MediaMetadata.Builder()
        .setTitle("")
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .build(),
    )
    .build()
}

/** URI of the silent wav bundled with the app, addressed as a raw resource. */
internal fun wearSentinelUri(packageName: String): Uri {
  return Uri.parse("android.resource://$packageName/raw/$SENTINEL_RESOURCE_PATH")
}
