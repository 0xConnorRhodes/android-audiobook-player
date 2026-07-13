package voice.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant

public data class SyncEvent(
    public val timestamp: Instant,
    public val action: String,
    public val success: Boolean,
    public val detail: String,
)

@SingleIn(AppScope::class)
@Inject
public class SyncLogger {

    private val _events = MutableStateFlow<List<SyncEvent>>(emptyList())
    public val events: StateFlow<List<SyncEvent>> = _events.asStateFlow()

    public fun log(action: String, success: Boolean, detail: String = "") {
        _events.update { current ->
            (current + SyncEvent(Instant.now(), action, success, detail)).takeLast(MAX_EVENTS)
        }
    }

    public fun clear() {
        _events.value = emptyList()
    }

    private companion object {
        const val MAX_EVENTS = 100
    }
}
