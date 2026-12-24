@file:Suppress("UnstableApiUsage")

import com.android.build.api.dsl.ManagedVirtualDevice
import com.google.firebase.crashlytics.buildtools.gradle.CrashlyticsExtension
import java.util.Properties

plugins {
  id("voice.app")
  id("voice.compose")
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.metro)
  alias(libs.plugins.crashlytics) apply false
  alias(libs.plugins.googleServices) apply false
}

val playGoogleServicesJson = layout.projectDirectory.file("src/play/google-services.json")
if (playGoogleServicesJson.asFile.canRead()) {
  pluginManager.apply(libs.plugins.googleServices.get().pluginId)
  pluginManager.apply(libs.plugins.crashlytics.get().pluginId)
}

android {

  namespace = "voice.app"

  dependenciesInfo {
    // disable the dependencies info in apks to allow reproducible builds
    // see https://github.com/PaulWoitaschek/Voice/discussions/2862#discussioncomment-13622836
    includeInApk = false
  }

  defaultConfig {
    applicationId = "com.connor.audiobook_player"
    // Release versioning: the estate's release script stamps
    // version.properties (untracked machine-local build state) at the
    // repo root; local builds without it fall back to a low development
    // versionCode so release builds can always install over them.
    val versionProps = Properties().apply {
      val f = rootProject.file("version.properties")
      if (f.isFile) f.inputStream().use { load(it) }
    }
    val releaseVersionCode = versionProps.getProperty("versionCode")?.toIntOrNull()
    val releaseVersionName = versionProps.getProperty("versionName")
    versionName = releaseVersionName
      ?: providers.gradleProperty("voice.versionName").orNull
      ?: "1.0"
    versionCode = releaseVersionCode
      ?: providers.gradleProperty("voice.versionCode").orNull?.toIntOrNull()
      ?: 1

    // Content hash of the app source, passed by scripts/android-release as
    // -Papp.sourceHash. Baked into the APK so the release script can verify
    // the built APK matches the source it was invoked against (see
    // read_apk_source_hash). Defaults to "dev" for normal local builds.
    buildConfigField(
      type = "String",
      name = "SOURCE_HASH",
      value = "\"SRCHASH:" + providers.gradleProperty("app.sourceHash").getOrElse("dev") + "\"",
    )

    testInstrumentationRunner = "voice.app.VoiceJUnitRunner"
  }

  val distributionFlavor = "distribution"
  flavorDimensions += distributionFlavor
  productFlavors {
    register("free") {
      dimension = distributionFlavor
      buildConfigField(type = "Boolean", name = "INCLUDE_ANALYTICS", value = "false")
      buildConfigField(type = "Boolean", name = "SUPPORT_DEVELOPMENT_INCLUDED", value = "true")
      pluginManager.withPlugin(libs.plugins.crashlytics.get().pluginId) {
        extensions.configure<CrashlyticsExtension>("firebaseCrashlytics") {
          mappingFileUploadEnabled = false
        }
      }
    }
    register("play") {
      dimension = distributionFlavor
      buildConfigField(type = "Boolean", name = "INCLUDE_ANALYTICS", value = "true")
      buildConfigField(type = "Boolean", name = "SUPPORT_DEVELOPMENT_INCLUDED", value = "false")
    }
  }

// Machine-local build configuration (never tracked; template:
// local.properties.example at the repo root). It lives at
// ~/.config/audiobook-player/local.properties so every checkout and
// worktree on the machine shares one file. The build fails without it
// rather than silently running on placeholder values.
val machineConfig = Properties().apply {
  val f = File(System.getProperty("user.home"), ".config/audiobook-player/local.properties")
  if (!f.isFile) {
    throw GradleException(
      "Missing machine-local build config: ${f.path}\n" +
        "Copy local.properties.example to that path and fill in real values."
    )
  }
  f.inputStream().use { load(it) }
}
fun machineConfigPath(key: String): File {
  val raw = machineConfig.getProperty(key)
    ?: throw GradleException(
      "Machine-local build config is missing required key: $key\n" +
        "See local.properties.example at the repo root."
    )
  val expanded = if (raw.startsWith("~")) {
    File(System.getProperty("user.home"), raw.drop(1).trimStart('/'))
  } else {
    File(raw)
  }
  if (!expanded.isFile) {
    throw GradleException(
      "Machine-local build config key $key points at a file that " +
        "does not exist: ${expanded.path}"
    )
  }
  return expanded
}
val debugKeystore = machineConfigPath("audiobook.debugKeystore")

  buildTypes {
    getByName("release") {
      isMinifyEnabled = true
      isShrinkResources = true
    }
    getByName("debug") {
      isMinifyEnabled = false
    }
    all {
      signingConfig = signingConfigs.getByName("debug").apply {
        storeFile = debugKeystore
      }
      setProguardFiles(
        listOf(
          getDefaultProguardFile("proguard-android-optimize.txt"),
          "proguard.pro",
        ),
      )
    }
  }

  testOptions {
    unitTests {
      isReturnDefaultValues = true
      isIncludeAndroidResources = true
    }
    animationsDisabled = true
    execution = "ANDROIDX_TEST_ORCHESTRATOR"
    managedDevices {
      allDevices.create("voiceDevice", ManagedVirtualDevice::class.java) {
        device = "Pixel 9"
        apiLevel = 33
      }
    }
  }

  lint {
    checkDependencies = true
    ignoreTestSources = true
    checkReleaseBuilds = false
    warningsAsErrors = providers.gradleProperty("voice.warningsAsErrors").getOrElse("false").toBooleanStrict()
  }

  packaging {
    with(resources.pickFirsts) {
      add("META-INF/atomicfu.kotlin_module")
      add("META-INF/core.kotlin_module")
    }
  }

  buildFeatures {
    buildConfig = true
  }
}

val validatePlayGoogleServices = tasks.register("validatePlayGoogleServices") {
  val playGoogleServicesJsonPath = playGoogleServicesJson.asFile.absolutePath

  doLast {
    check(File(playGoogleServicesJsonPath).canRead()) {
      "app/src/play/google-services.json is required for Play builds. " +
        "Use the free variant for F-Droid/GitHub builds."
    }
  }
}

tasks.matching { it.name in setOf("prePlayDebugBuild", "prePlayReleaseBuild") }.configureEach {
  dependsOn(validatePlayGoogleServices)
}

tasks.matching {
  val isPlayTask = it.name.contains("Play")
  !isPlayTask && (
    it.name.startsWith("process") && it.name.endsWith("GoogleServices") ||
      it.name.startsWith("injectCrashlytics")
    )
}.configureEach {
  enabled = false
}

dependencies {
  implementation(projects.core.strings)
  implementation(projects.core.ui)
  implementation(projects.core.common)
  implementation(projects.core.data.api)
  implementation(projects.core.data.impl)
  implementation(projects.core.playback)
  implementation(projects.core.scanner)
  implementation(projects.core.featureflag)
  implementation(projects.core.initializer)
  implementation(projects.core.sync)
  implementation(projects.features.playbackScreen)
  implementation(projects.navigation)
  implementation(projects.core.sleeptimer.api)
  implementation(projects.core.sleeptimer.impl)
  implementation(projects.features.sleepTimer)
  implementation(projects.features.settings)
  implementation(projects.features.folderPicker)
  implementation(projects.features.bookOverview)
  implementation(projects.core.search)
  implementation(projects.features.cover)
  implementation(projects.core.documentfile)
  implementation(projects.features.onboarding)
  implementation(projects.features.bookmark)
  implementation(projects.features.widget)

  implementation(libs.appCompat)
  implementation(libs.lifecycle.compose)
  implementation(libs.datastore)

  implementation(libs.navigation3.ui)

  implementation(libs.serialization.json)

  implementation(libs.coil)

  add("playImplementation", libs.firebase.crashlytics)
  add("playImplementation", libs.firebase.analytics)
  add("playImplementation", projects.core.logging.crashlytics)
  add("playImplementation", projects.features.review.play)
  add("playImplementation", projects.features.support.play)
  add("freeImplementation", projects.features.review.noop)
  add("freeImplementation", projects.features.support.free)

  implementation(projects.core.remoteconfig.api)
  add("playImplementation", projects.core.remoteconfig.firebase)
  add("freeImplementation", projects.core.remoteconfig.noop)

  implementation(projects.core.analytics.api)
  add("playImplementation", projects.core.analytics.firebase)
  add("freeImplementation", projects.core.analytics.noop)

  debugImplementation(projects.core.logging.debug)

  implementation(libs.androidxCore)

  testImplementation(libs.junit)
  testImplementation(libs.mockk)

  implementation(libs.media3.exoplayer)
  implementation(libs.media3.session)

  testImplementation(libs.androidX.test.runner)
  testImplementation(libs.androidX.test.junit)
  testImplementation(libs.compose.ui.testJunit)
  testImplementation(libs.androidX.test.core)
  testImplementation(libs.robolectric)
  testImplementation(libs.coroutines.test)
  testImplementation(kotlin("reflect"))

  debugImplementation(libs.compose.ui.testManifest)

  androidTestImplementation(platform(libs.compose.bom))
  androidTestImplementation(libs.androidX.test.runner)
  androidTestImplementation(libs.androidX.test.rules)
  androidTestImplementation(libs.androidX.test.junit)
  androidTestImplementation(libs.media3.testUtils.core)
  androidTestImplementation(libs.kotlin.testJunit)
  androidTestImplementation(libs.androidX.test.services)
  androidTestImplementation(libs.compose.ui.testJunit)
  androidTestImplementation(libs.coroutines.test)
  androidTestUtil(libs.androidX.test.orchestrator)
}

// Media test fixtures are a never-tracked class; they are synthesized
// locally by scripts/bin/generate-test-fixtures.py (ffmpeg) if missing.
val generateTestFixtures = tasks.register<Exec>("generateTestFixtures") {
  workingDir = rootProject.projectDir
  commandLine("python3", "scripts/bin/generate-test-fixtures.py")
}
tasks.matching { it.name.contains("AndroidTest") && it.name.contains("Assets") }
  .configureEach { dependsOn(generateTestFixtures) }
