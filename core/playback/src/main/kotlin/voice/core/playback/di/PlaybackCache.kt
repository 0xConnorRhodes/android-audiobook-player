package voice.core.playback.di

import dev.zacsweers.metro.Qualifier

/**
 * Qualifier for the Media3 playback disk [androidx.media3.datasource.cache.Cache].
 *
 * A single-file audiobook (one big m4b) is split into many clipped media items,
 * one per chapter mark, all pointing at the same underlying (WebDAV) URL. Without
 * a cache each chapter boundary forces a fresh HTTP range request + extractor
 * re-init, which over a remote connection stalls or fails outright — see
 * `learnings/chapter-boundary-stall-on-streamed-m4b.md`. The cache serves those
 * boundary reads from already-buffered bytes so playback is seamless.
 */
@Qualifier
annotation class PlaybackCache
