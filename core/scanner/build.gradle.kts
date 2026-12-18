plugins {
  id("voice.library")
  alias(libs.plugins.metro)
}

kotlin {
  explicitApi()
}

dependencies {
  implementation(projects.core.data.api)
  implementation(projects.core.initializer)
  implementation(projects.core.sync)

  implementation(libs.slf4j.noop)
  implementation(libs.jebml)
  implementation(libs.jaudiotagger)
  implementation(libs.androidxCore)
  implementation(libs.documentFile)
  implementation(libs.media3.inspector)
  implementation(libs.coroutines.guava)

  testImplementation(projects.core.data.impl)
  testImplementation(libs.junit)
  testImplementation(libs.androidX.test.runner)
  testImplementation(libs.androidX.test.core)
  testImplementation(libs.androidX.test.junit)
  testImplementation(libs.mockk)
  testImplementation(libs.coroutines.test)
  testImplementation(libs.robolectric)
}

// Media test fixtures are a never-tracked class; they are synthesized
// locally by scripts/bin/generate-test-fixtures.py (ffmpeg) if missing.
val generateTestFixtures = tasks.register<Exec>("generateTestFixtures") {
  workingDir = rootProject.projectDir
  commandLine("python3", "scripts/bin/generate-test-fixtures.py")
}
tasks.matching { it.name.startsWith("process") && it.name.contains("UnitTest") }
  .configureEach { dependsOn(generateTestFixtures) }
