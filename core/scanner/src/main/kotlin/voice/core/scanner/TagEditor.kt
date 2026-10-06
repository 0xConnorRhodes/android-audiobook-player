package voice.core.scanner

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

// Pure JVM so it can be tested without Robolectric. jaudiotagger supports
// mp3, mp4/m4a/m4b, flac and ogg — opus and matroska are not supported and
// fail with CannotReadException, which callers report as a failed file.
internal object TagEditor {

  fun setArtist(file: File, artist: String) {
    val audioFile = AudioFileIO.read(file)
    val tag = audioFile.getTagOrCreateAndSetDefault()
    tag.setField(FieldKey.ARTIST, artist)
    audioFile.commit()
  }
}
