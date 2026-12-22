plugins {
  id("voice.library")
  alias(libs.plugins.metro)
  alias(libs.plugins.kotlin.serialization)
}

android {
  buildFeatures {
    buildConfig = false
  }
}

kotlin {
  explicitApi()
}

dependencies {
  implementation(projects.core.data.api)
  implementation(projects.core.documentfile)
  implementation(projects.core.common)
  implementation(projects.core.initializer)
  implementation(projects.core.logging.api)
  implementation(libs.okhttp)
  implementation(libs.androidxCore)
  implementation(libs.serialization.json)
  implementation(libs.datastore)

  testImplementation(libs.bundles.testing.jvm)
  // Real org.json for JVM tests: the android.jar stub throws on optString.
  testImplementation("org.json:json:20240303")
}