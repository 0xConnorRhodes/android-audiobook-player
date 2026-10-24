plugins {
  id("voice.library")
  alias(libs.plugins.metro)
  alias(libs.plugins.kotlin.serialization)
}

apply(from = rootProject.file("../secrets.gradle"))

fun appSecret(property: String, extract: String): String =
  (extra["appSecretLiteral"] as groovy.lang.Closure<*>).call(property, extract) as String

android {
  buildFeatures {
    buildConfig = true
  }
  defaultConfig {
    // sops couchdb/adminPassword and api/serverKey, baked in at build time.
    buildConfigField("String", "COUCH_PASSWORD", appSecret("couchPassword", """["couchdb"]["adminPassword"]"""))
    buildConfigField("String", "API_KEY", appSecret("apiServerKey", """["api"]["serverKey"]"""))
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
  implementation(libs.serialization.json)
  implementation(libs.datastore)

  testImplementation(libs.bundles.testing.jvm)
}