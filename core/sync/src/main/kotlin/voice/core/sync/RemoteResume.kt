package voice.core.sync

import voice.core.data.ChapterId
import java.time.Instant

public data class RemoteResume(
  val chapterId: ChapterId,
  val positionMs: Long,
  val updatedAt: Instant,
)

/**
 * Where the per-chapter remote docs say to resume: the doc written most
 * recently after [since]. A finished doc means that device ran off the end
 * of the chapter — the web player writes `finished=true, positionMs=0` at
 * chapter end before the next chapter has a doc — so resume at the start of
 * the next chapter in [chapters] instead of replaying the finished one.
 * Matters for books ripped as many short files. Null when no doc is newer
 * than [since]. Timestamps compare as parsed Instants (see
 * [parseSyncTimestamp]), never as raw strings.
 */
public fun latestRemoteResume(
  remote: Map<ChapterId, ProgressResult>,
  chapters: List<ChapterId>,
  since: Instant,
): RemoteResume? {
  val (chapterId, progress) = remote.entries
    .filter { isRemoteNewer(it.value.updatedAt, since) }
    .maxByOrNull { parseSyncTimestamp(it.value.updatedAt) ?: Instant.EPOCH }
    ?: return null
  val updatedAt = parseSyncTimestamp(progress.updatedAt) ?: Instant.now()
  if (progress.finished) {
    val index = chapters.indexOf(chapterId)
    val next = if (index >= 0) chapters.getOrNull(index + 1) else null
    if (next != null) return RemoteResume(next, 0L, updatedAt)
  }
  return RemoteResume(chapterId, progress.positionMs, updatedAt)
}
