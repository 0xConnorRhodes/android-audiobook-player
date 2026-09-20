package voice.core.playback

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import voice.core.data.BookId
import voice.core.data.ChapterId

/**
 * Bridges [voice.core.playback.player.VoicePlayer] (where the remote-position
 * reconcile runs) with the playback screen (which talks to the player over
 * MediaController IPC and cannot reach it directly). When the remote position
 * is far ahead of local, the player calls [offer]; the UI renders the prompt
 * and calls [respond], which forwards the decision to the [responder] the
 * player installed.
 */
@SingleIn(AppScope::class)
@Inject
public class RemotePositionPrompter {

  public data class Prompt(
    val bookId: BookId,
    val chapterId: ChapterId,
    val chapterName: String?,
    val positionMs: Long,
  )

  private val _prompt = MutableStateFlow<Prompt?>(null)
  public val prompt: StateFlow<Prompt?> = _prompt.asStateFlow()

  internal var responder: ((seek: Boolean, prompt: Prompt) -> Unit)? = null

  internal fun offer(prompt: Prompt) {
    _prompt.value = prompt
  }

  internal fun clear() {
    _prompt.value = null
  }

  public fun respond(seek: Boolean) {
    val current = _prompt.value ?: return
    _prompt.value = null
    responder?.invoke(seek, current)
  }
}
