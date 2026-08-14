plugins {
  id("voice.library")
  id("voice.compose")
  alias(libs.plugins.metro)
}

dependencies {
  implementation(projects.core.ui)
  implementation(projects.core.common)
  implementation(projects.core.strings)
  implementation(projects.core.sync)
  implementation(projects.core.logging.api)
  implementation(projects.navigation)

  implementation(libs.coil)
  implementation(libs.androidxCore)
}
