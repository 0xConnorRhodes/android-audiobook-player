package voice.core.sync

/**
 * The intents the download engine fires and handles. The Android
 * components (the foreground service and the notification's cancel
 * receiver) live in the app module; core.sync reaches them by action
 * plus package, never by class, so the engine stays free of app
 * imports.
 */
public object DownloadIntents {
  /** Start (or enqueue) the download of the extra book. */
  public const val ACTION_START_DOWNLOAD: String = "voice.core.sync.action.START_DOWNLOAD"

  /** Cancel the download of the extra book and discard its partial copy. */
  public const val ACTION_CANCEL_DOWNLOAD: String = "voice.core.sync.action.CANCEL_DOWNLOAD"

  public const val EXTRA_FOLDER_NAME: String = "voice.core.sync.extra.FOLDER_NAME"
  public const val EXTRA_TITLE: String = "voice.core.sync.extra.TITLE"
}
