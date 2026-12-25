plugins {
  id("voice.library")
  id("voice.compose")
  alias(libs.plugins.metro)
}

dependencies {
  implementation(projects.core.common)
  implementation(projects.navigation)
  implementation(projects.core.strings)
  implementation(projects.core.featureflag)
  implementation(projects.core.playback)
  implementation(projects.core.ui)
  implementation(projects.core.remoteconfig.api)
  implementation(projects.core.data.api)
  implementation(projects.core.sync)

  implementation(libs.androidxCore)

  testImplementation(libs.bundles.testing.jvm)
  testImplementation(libs.molecule)
  testImplementation(libs.turbine)
  testImplementation(libs.compose.ui.testJunit)

  debugImplementation(libs.compose.ui.testManifest)
}

android {
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
    }
  }
}
