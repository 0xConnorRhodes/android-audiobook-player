package voice.features.settings

import java.io.File

internal sealed interface SettingsViewEffect {
  data object DeveloperMenuUnlocked : SettingsViewEffect

  /** The diagnostics events file to share, resolved by the view model. */
  data class ShareDiagnostics(val file: File) : SettingsViewEffect

  /** No diagnostics file exists yet (never enabled, or nothing recorded). */
  data object NoDiagnosticsFile : SettingsViewEffect
}
