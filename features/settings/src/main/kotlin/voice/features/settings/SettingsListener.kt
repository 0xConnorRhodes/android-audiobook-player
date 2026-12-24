package voice.features.settings

import voice.core.data.ThemeColorScheme
import voice.core.data.ThemeMode
import java.time.LocalTime

interface SettingsListener {
  fun close()
  fun onThemeModeRowClick()
  fun onThemeColorSchemeRowClick()
  fun setThemeMode(themeMode: ThemeMode)
  fun setThemeColorScheme(themeColorScheme: ThemeColorScheme)
  fun toggleGrid()
  fun seekAmountChanged(seconds: Int)
  fun swipeDownDismissChanged(distanceDp: Int)
  fun onSeekAmountRowClick()
  fun onSwipeDownDismissRowClick()
  fun autoRewindAmountChang(seconds: Int)
  fun onAutoRewindRowClick()
  fun dismissDialog()
  fun getSupport()
  fun suggestIdea()
  fun openBugReport()
  fun openTranslations()
  fun openFaq()
  fun openSupportVoice()
  fun setAutoSleepTimer(checked: Boolean)
  fun setAutoSleepTimerStart(time: LocalTime)
  fun setAutoSleepTimerEnd(time: LocalTime)
  fun toggleAnalytics()
  fun openFolderPicker()
  fun openOnDeck()
  fun onAppVersionClick()
  fun clearSyncLog()

  fun openDeveloperMenu()

  fun onSyncServerRowClick(dialog: SettingsViewState.Dialog)
  fun setSyncServerValue(dialog: SettingsViewState.Dialog, value: String)
  fun toggleDiagnostics(checked: Boolean)
  fun shareDiagnostics()
  fun toggleSdCard(checked: Boolean)
  fun testSyncConnection()
  fun testApiConnection()
  suspend fun importServerSettings(fields: Map<String, String>): List<voice.core.sync.ImportSectionResult> = emptyList()

  companion object {
    fun noop() = object : SettingsListener {
      override fun close() {}
      override fun onThemeModeRowClick() {}
      override fun onThemeColorSchemeRowClick() {}
      override fun setThemeMode(themeMode: ThemeMode) {}
      override fun setThemeColorScheme(themeColorScheme: ThemeColorScheme) {}
      override fun toggleGrid() {}
      override fun seekAmountChanged(seconds: Int) {}
      override fun swipeDownDismissChanged(distanceDp: Int) {}
      override fun onSeekAmountRowClick() {}
      override fun onSwipeDownDismissRowClick() {}
      override fun autoRewindAmountChang(seconds: Int) {}
      override fun onAutoRewindRowClick() {}
      override fun dismissDialog() {}
      override fun getSupport() {}
      override fun suggestIdea() {}
      override fun openBugReport() {}
      override fun openTranslations() {}
      override fun openFaq() {}
      override fun openSupportVoice() {}
      override fun setAutoSleepTimer(checked: Boolean) {}
      override fun setAutoSleepTimerStart(time: LocalTime) {}
      override fun setAutoSleepTimerEnd(time: LocalTime) {}
      override fun toggleAnalytics() {}
      override fun openFolderPicker() {}
      override fun openOnDeck() {}
      override fun onAppVersionClick() {}
      override fun clearSyncLog() {}
      override fun openDeveloperMenu() {}
      override fun onSyncServerRowClick(dialog: SettingsViewState.Dialog) {}
      override fun setSyncServerValue(dialog: SettingsViewState.Dialog, value: String) {}
      override fun toggleDiagnostics(checked: Boolean) {}
      override fun shareDiagnostics() {}
      override fun toggleSdCard(checked: Boolean) {}
      override fun testSyncConnection() {}
      override fun testApiConnection() {}
      override suspend fun importServerSettings(fields: Map<String, String>) = emptyList<voice.core.sync.ImportSectionResult>()
    }
  }
}
