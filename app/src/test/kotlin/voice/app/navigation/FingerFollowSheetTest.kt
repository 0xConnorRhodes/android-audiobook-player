package voice.app.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * Settle-threshold tests for the playback sheet's collapse drag (Podcasts'
 * player-collapse rule, copied exactly): a downward drag of at least 150dp
 * at release settles collapsed (onBack), anything less springs back open.
 */
// A bare Application: the sheet is pure Compose, and booting the real
// VoiceApp graph would bind the media controller inside the Robolectric
// idle drain (media3 NPEs on the shadow service connection).
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FingerFollowSheetTest {

  @get:Rule
  val rule = createComposeRule()

  private val dismiss = mutableStateOf(true)

  private fun setContent(
    dismissDistanceDp: Int = 150,
    onBack: () -> Unit = {},
  ): MutableState<Int> {
    val backCount = mutableStateOf(0)
    rule.setContent {
      val fraction = remember { Animatable(0f) }
      FingerFollowSheet(
        fraction = fraction,
        openExpanded = false,
        swipeDownDismissDp = dismissDistanceDp,
        swipeDismissEnabled = dismiss,
        onBack = { backCount.value++; onBack() },
      ) {
        Box(Modifier.fillMaxSize())
      }
    }
    rule.waitForIdle()
    return backCount
  }

  @Test
  fun dragPastTheSettleDistanceCollapses() {
    val backCount = setContent { }

    // 400px: past the 150dp settle distance (150px at Robolectric's density).
    rule.onRoot().performTouchInput {
      down(center)
      moveBy(Offset(0f, 400f))
      up()
    }
    rule.waitUntil(5_000) { backCount.value == 1 }
  }

  @Test
  fun shortDragSpringsBackOpen() {
    val backCount = setContent { }

    // 80px: below the 150dp settle distance — the sheet springs back open.
    rule.onRoot().performTouchInput {
      down(center)
      moveBy(Offset(0f, 80f))
      up()
    }
    rule.waitForIdle()

    assertEquals(0, backCount.value)
  }

  @Test
  fun dragPastTheSettleDistanceDoesNotDismissWhenSwipeIsGated() {
    val backCount = setContent { }
    dismiss.value = false

    rule.onRoot().performTouchInput {
      down(center)
      moveBy(Offset(0f, 400f))
      up()
    }
    rule.waitForIdle()

    // Clip-panel protection: even a full commit-distance drag springs back.
    assertEquals(0, backCount.value)
  }

  @Test
  fun configuredDistanceShrinksTheCommitDistance() {
    val backCount = setContent(dismissDistanceDp = 50)

    // Robolectric density is 1: with the vertical touch slop (~21px) eaten
    // by the detector, 40px of travel applies ~19px (under a 50dp commit)
    // and 100px applies ~79px (over it). The sheet must use the configured
    // distance, not the 150dp default.
    rule.onRoot().performTouchInput {
      down(center)
      moveBy(Offset(0f, 40f))
      up()
    }
    rule.waitForIdle()
    assertEquals(0, backCount.value)

    rule.onRoot().performTouchInput {
      down(center)
      moveBy(Offset(0f, 100f))
      up()
    }
    // The settle animation + the queued scope launches need the test
    // scheduler to run; poll instead of a single idle check.
    rule.waitUntil(5_000) { backCount.value == 1 }
  }

  @Test
  fun defaultDistanceIs150dp() {
    val backCount = setContent()

    // 200px: past 150dp at density 1, so the default commit distance (not
    // a smaller one) is in force.
    rule.onRoot().performTouchInput {
      down(center)
      moveBy(Offset(0f, 200f))
      up()
    }
    rule.waitUntil(5_000) { backCount.value == 1 }
  }

  @Test
  fun reverseMidDragJudgesByReleasePosition() {
    val backCount = setContent { }

    // Down 300px, back up 200px: net 100px is below the settle distance —
    // the release position decides, not the furthest point reached.
    rule.onRoot().performTouchInput {
      down(center)
      moveBy(Offset(0f, 300f))
      moveBy(Offset(0f, -200f))
      up()
    }
    rule.waitForIdle()

    assertEquals(0, backCount.value)
  }
}
