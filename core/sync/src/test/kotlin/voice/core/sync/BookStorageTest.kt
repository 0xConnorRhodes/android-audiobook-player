package voice.core.sync

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BookStorageTest {

  private fun roots(withSd: Boolean): Pair<BookStorageRoots, Pair<File, File?>> {
    val internal = java.nio.file.Files.createTempDirectory("internal-books").toFile()
    val sd = if (withSd) java.nio.file.Files.createTempDirectory("sd-books").toFile() else null
    return BookStorageRoots(internal, sd) to (internal to sd)
  }

  private fun writeBook(root: File, folder: String, fileName: String = "01.mp3") {
    val dir = File(root, folder)
    dir.mkdirs()
    File(dir, fileName).writeBytes(byteArrayOf(1, 2, 3))
  }

  @Test
  fun `downloads go to internal storage by default`() {
    val (roots, dirs) = roots(withSd = true)
    assertEquals(dirs.first, roots.downloadDir(useSdCard = false))
  }

  @Test
  fun `downloads go to the sd card when the toggle is on and a card is present`() {
    val (roots, dirs) = roots(withSd = true)
    assertEquals(dirs.second, roots.downloadDir(useSdCard = true))
  }

  @Test
  fun `toggle on without a card falls back to internal storage`() {
    val (roots, dirs) = roots(withSd = false)
    assertFalse(roots.sdAvailable())
    assertEquals(dirs.first, roots.downloadDir(useSdCard = true))
  }

  @Test
  fun `a book downloaded to the sd card stays visible after the toggle turns off`() {
    val (roots, dirs) = roots(withSd = true)
    writeBook(dirs.second!!, "Test Book")
    // The toggle only chooses where new downloads go; the library
    // reads both locations either way.
    assertTrue(roots.isDownloaded("Test Book"))
    assertEquals(listOf(File(dirs.second, "Test Book")), roots.existingBookDirs("Test Book"))
  }

  @Test
  fun `a book on internal storage stays visible after the toggle turns on`() {
    val (roots, dirs) = roots(withSd = true)
    writeBook(dirs.first, "Test Book")
    assertTrue(roots.isDownloaded("Test Book"))
  }

  @Test
  fun `partial files do not count as downloaded`() {
    val (roots, dirs) = roots(withSd = true)
    writeBook(dirs.first, "Test Book", "01.mp3.part")
    assertFalse(roots.isDownloaded("Test Book"))
  }

  @Test
  fun `delete local removes the book from the sd card that holds it`() {
    val (roots, dirs) = roots(withSd = true)
    writeBook(dirs.second!!, "Test Book")
    assertTrue(roots.deleteLocal("Test Book"))
    assertFalse(File(dirs.second, "Test Book").exists())
    assertFalse(roots.isDownloaded("Test Book"))
  }

  @Test
  fun `delete local removes copies from both locations`() {
    val (roots, dirs) = roots(withSd = true)
    writeBook(dirs.first, "Test Book")
    writeBook(dirs.second!!, "Test Book")
    assertTrue(roots.deleteLocal("Test Book"))
    assertFalse(roots.isDownloaded("Test Book"))
  }
}
