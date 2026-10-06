package voice.core.scanner

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TagEditorTest {

  @Rule
  @JvmField
  val tempFolder = TemporaryFolder()

  @Test
  fun `writes artist to mp3`() = testFixture("tag_edit_demo.mp3")

  @Test
  fun `writes artist to m4a`() = testFixture("tag_edit_demo.m4a")

  @Test
  fun `creates tag when missing`() {
    val file = copyFixture("tag_edit_demo.m4a")
    TagEditor.setArtist(file, "Author")
    TagEditor.setArtist(file, "Second Author")
    assertEquals("Second Author", readArtist(file))
  }

  private fun testFixture(filename: String) {
    val file = copyFixture(filename)
    TagEditor.setArtist(file, "Jay Kristoff")
    assertEquals("Jay Kristoff", readArtist(file))
  }

  private fun copyFixture(filename: String): File {
    val target = tempFolder.root.resolve(filename)
    javaClass.classLoader!!.getResourceAsStream(filename)!!.use { input ->
      target.outputStream().use { output ->
        input.copyTo(output)
      }
    }
    return target
  }

  private fun readArtist(file: File): String {
    return AudioFileIO.read(file).getTag().getFirst(FieldKey.ARTIST)
  }
}
