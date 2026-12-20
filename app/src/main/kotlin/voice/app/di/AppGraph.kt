package voice.app.di

import voice.app.features.widget.BaseWidgetProvider
import voice.features.widget.WidgetGraph

interface AppGraph : WidgetGraph {

  /** Entry points for the ADB settings import (AdbImportProvider /
   *  AdbImportActivity): the same singleton instances the settings
   *  screen reads, writes, and probes with. */
  val syncSettings: voice.core.sync.SyncSettings
  val connectionTester: voice.core.sync.ConnectionTester

  fun inject(target: App)
  override fun inject(target: BaseWidgetProvider)
}
