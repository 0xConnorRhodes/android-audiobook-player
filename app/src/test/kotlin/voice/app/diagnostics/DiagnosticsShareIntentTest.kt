package voice.app.diagnostics

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import voice.features.settings.views.diagnosticsShareIntent
import java.io.File

/**
 * The diagnostics share hand-off, resolved against the real manifest
 * (both FileProvider entries, the paths xml) the way the Settings
 * screen's Share diagnostics row does.
 *
 * Regression family: a diagnostics paths file must declare ancestor
 * directories of the shared files, never the files themselves — the
 * Music Player's paths once named last_crash.json as a root and
 * FileProvider took path.substring(root.length() + 1) off a path
 * equal to the root, crashing before the sheet appeared. The URI
 * resolution below fails with that exact exception if the paths
 * degrade back to a file-as-root form.
 *
 * The diagnostics provider also carries its own FileProvider
 * subclass: with the cover and diagnostics providers on one class,
 * Android 15 resolves an acquire of the diagnostics authority
 * against the cover record ("does not match the one of the
 * contentProvider"), and the share sheet cannot read the preview.
 */
@RunWith(AndroidJUnit4::class)
class DiagnosticsShareIntentTest {

  private fun context(): Context = ApplicationProvider.getApplicationContext()

  private fun writeEventsFile(): File {
    val file = File(context().filesDir, "telemetry/events.jsonl")
    file.parentFile.mkdirs()
    file.writeText("""{"type":"app_start","device":"voice"}""" + "\n")
    return file
  }

  @Test
  fun `the share handoff resolves under the telemetry root and carries the stream`() {
    val file = writeEventsFile()
    val expected = FileProvider.getUriForFile(
      context(),
      context().packageName + ".diagnosticsprovider",
      file,
    )
    assertTrue("no content scheme: $expected", expected.scheme == "content")
    assertEquals("/telemetry/events.jsonl", expected.path)

    // One method for the whole hand-off: FileProvider caches its
    // parsed roots statically per authority, which cannot follow
    // Robolectric's per-method tmp dirs.
    val intent = diagnosticsShareIntent(
      file,
      context().packageName + ".diagnosticsprovider",
      context(),
    )

    assertEquals(Intent.ACTION_CHOOSER, intent.action)
    val send = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
    assertEquals(Intent.ACTION_SEND, send.action)
    assertEquals("application/json", send.type)
    @Suppress("DEPRECATION")
    val uri = send.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)!!
    assertEquals(expected, uri)
    assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    assertEquals(uri, send.clipData!!.getItemAt(0).uri)
    assertEquals(file.name, send.clipData!!.description.label.toString())
  }

  @Test
  fun `the diagnostics provider is not the cover provider class`() {
    val pm = context().packageManager
    val diagnostics = pm.resolveContentProvider(
      context().packageName + ".diagnosticsprovider",
      0,
    )!!
    val cover = pm.resolveContentProvider(
      context().packageName + ".coverprovider",
      0,
    )!!
    assertEquals(DiagnosticsSharingFileProvider::class.java.name, diagnostics.name)
    assertNotEquals(diagnostics.name, cover.name)
  }
}
