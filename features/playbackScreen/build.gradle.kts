plugins {
  id("voice.library")
  id("voice.compose")
  alias(libs.plugins.metro)
}

dependencies {
  implementation(projects.navigation)
  implementation(projects.core.common)
  implementation(projects.core.strings)
  implementation(projects.core.playback)
  implementation(projects.core.data.api)
  implementation(projects.core.featureflag)
  implementation(projects.core.ui)
  implementation(projects.core.sleeptimer.api)
  implementation(projects.features.sleepTimer)

  implementation(libs.coil)
  implementation(libs.androidxCore)
  implementation(libs.navigation3.ui)
  implementation(libs.coroutines.guava)
  implementation(libs.media3.transformer)
  implementation(projects.core.documentfile)

  testImplementation(libs.molecule)
  testImplementation(libs.turbine)
  testImplementation(libs.androidX.test.core)
  testImplementation(libs.androidX.test.junit)
  testImplementation(libs.robolectric)
  testImplementation(platform(libs.compose.bom))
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
