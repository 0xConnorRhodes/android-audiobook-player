package voice.features.playbackScreen.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class FormatHoursMinutesTest {

  @Test
  fun zero() {
    assertEquals(expected = "0:00", actual = Duration.ZERO.formatHoursMinutes())
  }

  @Test
  fun halfHour() {
    assertEquals(expected = "0:30", actual = 30.minutes.formatHoursMinutes())
  }

  @Test
  fun tenMinutes() {
    assertEquals(expected = "0:10", actual = 10.minutes.formatHoursMinutes())
  }

  @Test
  fun overAnHour() {
    assertEquals(expected = "1:30", actual = (1.hours + 30.minutes).formatHoursMinutes())
  }

  @Test
  fun wholeHours() {
    assertEquals(expected = "12:00", actual = 12.hours.formatHoursMinutes())
  }

  @Test
  fun screenshotExample() {
    assertEquals(expected = "8:42", actual = (8.hours + 42.minutes).formatHoursMinutes())
    assertEquals(expected = "0:45", actual = 45.minutes.formatHoursMinutes())
  }

  @Test
  fun secondsAreDropped() {
    assertEquals(expected = "0:26", actual = (26.minutes + 18.seconds).formatHoursMinutes())
  }
}
