package voice.features.playbackScreen.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class FormatHoursTest {

  @Test
  fun zero() {
    assertEquals(expected = "0.0h", actual = Duration.ZERO.formatHours())
  }

  @Test
  fun halfHour() {
    assertEquals(expected = "0.5h", actual = 30.minutes.formatHours())
  }

  @Test
  fun roundedUp() {
    assertEquals(expected = "0.2h", actual = 10.minutes.formatHours())
  }

  @Test
  fun overAnHour() {
    assertEquals(expected = "1.5h", actual = (1.hours + 30.minutes).formatHours())
  }

  @Test
  fun wholeHours() {
    assertEquals(expected = "12.0h", actual = 12.hours.formatHours())
  }
}
