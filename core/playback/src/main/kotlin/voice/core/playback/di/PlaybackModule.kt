package voice.core.playback.di

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaLibraryService
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import voice.core.featureflag.FeatureFlag
import voice.core.featureflag.Media3AudioOffloadFeatureFlagQualifier
import voice.core.playback.misc.VolumeGain
import voice.core.playback.notification.MainActivityIntentProvider
import voice.core.playback.player.DurationInconsistenciesUpdater
import voice.core.playback.player.OnlyAudioRenderersFactory
import voice.core.playback.player.VoicePlayer
import voice.core.playback.player.onAudioSessionIdChanged
import voice.core.playback.playstate.PlayStateDelegatingListener
import voice.core.playback.playstate.PlaybackErrorRecovery
import voice.core.playback.playstate.PlaybackTelemetry
import voice.core.playback.playstate.PositionUpdater
import voice.core.playback.session.LibrarySessionCallback
import voice.core.playback.session.WearSessionPlayer
import voice.core.playback.session.wearSentinelUri
import voice.core.playback.session.PlaybackService

@ContributesTo(PlaybackScope::class)
interface PlaybackModule {

  @Provides
  @SingleIn(PlaybackScope::class)
  fun mediaSourceFactory(context: Context): MediaSource.Factory {
    val httpFactory = DefaultHttpDataSource.Factory()
    val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
    val extractorsFactory = DefaultExtractorsFactory()
      .setConstantBitrateSeekingEnabled(true)
    return DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
  }

  @Provides
  @SingleIn(PlaybackScope::class)
  fun player(
    context: Context,
    onlyAudioRenderersFactory: OnlyAudioRenderersFactory,
    mediaSourceFactory: MediaSource.Factory,
    playStateDelegatingListener: PlayStateDelegatingListener,
    positionUpdater: PositionUpdater,
    playbackTelemetry: PlaybackTelemetry,
    playbackErrorRecovery: PlaybackErrorRecovery,
    volumeGain: VolumeGain,
    durationInconsistenciesUpdater: DurationInconsistenciesUpdater,
    @Media3AudioOffloadFeatureFlagQualifier media3AudioOffloadFeatureFlag: FeatureFlag<Boolean>,
  ): Player {
    // SPEECH content type is load-bearing: media3 pauses on every focus-loss
    // type (including transient-can-duck) only when contentType == SPEECH;
    // otherwise a can-duck steal fades the volume instead of stopping playback,
    // and the listener misses audio. Keep SPEECH so focus steals stop audio
    // instantly.
    val audioAttributes = AudioAttributes.Builder()
      .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
      .setUsage(C.USAGE_MEDIA)
      .build()

    return ExoPlayer.Builder(context, onlyAudioRenderersFactory, mediaSourceFactory)
      .setAudioAttributes(audioAttributes, true)
      .setHandleAudioBecomingNoisy(true)
      .setWakeMode(C.WAKE_MODE_LOCAL)
      .build()
      .also { player ->
        if (media3AudioOffloadFeatureFlag.get()) {
          player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setAudioOffloadPreferences(
              TrackSelectionParameters.AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                .setIsGaplessSupportRequired(true)
                .setIsSpeedChangeSupportRequired(true)
                .build(),
            )
            .build()
        }
        playStateDelegatingListener.attachTo(player)
        positionUpdater.attachTo(player)
        playbackTelemetry.attachTo(player)
        playbackErrorRecovery.attachTo(player)
        durationInconsistenciesUpdater.attachTo(player)
        player.onAudioSessionIdChanged {
          volumeGain.audioSessionId = it
        }
      }
  }

  @Provides
  @SingleIn(PlaybackScope::class)
  fun scope(): CoroutineScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

  @Provides
  @SingleIn(PlaybackScope::class)
  fun session(
    service: PlaybackService,
    player: VoicePlayer,
    callback: LibrarySessionCallback,
    mainActivityIntentProvider: MainActivityIntentProvider,
    context: Context,
  ): MediaLibraryService.MediaLibrarySession {
    // The session gets WearSessionPlayer, not the raw VoicePlayer: it
    // presents sentinel windows around the chapters so the Wear OS
    // companion's timeline-derived next/previous booleans are true at
    // every chapter position (see WearSessionPlayer). The app itself
    // and the callback keep using VoicePlayer directly.
    return MediaLibraryService.MediaLibrarySession.Builder(
      service,
      WearSessionPlayer(player, wearSentinelUri(context.packageName)),
      callback,
    )
      .setSessionActivity(mainActivityIntentProvider.toCurrentBook())
      // No media button preferences on purpose: while SLOT_BACK /
      // SLOT_FORWARD buttons are in the session's custom layout, Media3's
      // legacy stub strips ACTION_SKIP_TO_PREVIOUS / ACTION_SKIP_TO_NEXT
      // from the PlaybackState, and those two actions are exactly what
      // enable the Wear OS media card's seek arrows (VoicePlayer maps
      // them to fixed 30 s chapter-clamped seeks). Without preferences
      // the notification falls back to the default previous / play /
      // next buttons, which dispatch those same 30 s seeks.
      .build()
  }
}
