package voice.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import voice.core.playback.R as PlaybackR

/**
 * The remote front door (the Music Player pattern): the automation launcher fires
 * this translucent trampoline with the gadget `intent` command — component
 * `voice.app.RemoteCommandActivity`, action [ACTION_COMMAND], extras
 * [EXTRA_CMD] (string, JSON command object) and [EXTRA_COMMAND_ID] (string,
 * the automation's command id, logged verbatim).
 *
 * Being an activity puts the app in the foreground, where Android grants
 * audio focus (the music player's spike finding — background processes are
 * denied, and playback then never begins). The single v1 command `play`
 * launches MainActivity with the `playCurrent` action: the app opens on
 * the current book and [StartDestinationProvider] resumes it at its saved
 * position (PlayerController.play); with no current book the app just
 * opens. Logs a result line the automation's e2e and debugging can check; a failed
 * command posts a notification with the raw reason (Connor's rule: no
 * sanitized errors).
 */
class RemoteCommandActivity : AppCompatActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val commandId = intent?.getStringExtra(EXTRA_COMMAND_ID) ?: ""
    val cmdJson = intent?.getStringExtra(EXTRA_CMD) ?: ""
    val action = runCatching { JSONObject(cmdJson).optString("action", "") }.getOrDefault("")

    if (action == ACTION_PLAY) {
      // The "playCurrent" MainActivity action: opens on the current book
      // AND plays it (no current book: opens the library).
      startActivity(
        Intent(this, MainActivity::class.java)
          .setAction(ACTION_PLAY_CURRENT)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
      )
      Log.i(TAG, "remote command id=$commandId status=started")
    } else {
      val reason = when {
        action.isBlank() -> "unreadable or blank cmd: $cmdJson"
        else -> "unknown action: $action"
      }
      Log.i(TAG, "remote command id=$commandId status=failed reason=$reason")
      notifyFailure(this, reason)
    }
    finish()
  }

  private fun notifyFailure(context: Context, reason: String) {
    val nm = context.getSystemService(NotificationManager::class.java)
    // Notification channels exist on API 26 and above; below that the
    // compat builder posts without one.
    if (android.os.Build.VERSION.SDK_INT >= 26) {
      if (nm.getNotificationChannel(CHANNEL_ID) == null) {
        nm.createNotificationChannel(
          NotificationChannel(CHANNEL_ID, "Remote commands", NotificationManager.IMPORTANCE_DEFAULT),
        )
      }
    }
    val notification: Notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(PlaybackR.drawable.ic_notification)
      .setContentTitle("Audiobook command failed")
      .setContentText(reason)
      .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
      .setAutoCancel(true)
      .build()
    runCatching { nm.notify(NOTIFICATION_ID, notification) }
  }

  companion object {
    private const val TAG = "RemoteCommand"
    private const val CHANNEL_ID = "remote_commands"
    private const val NOTIFICATION_ID = 4712
    private const val ACTION_PLAY = "play"

    /** MainActivity action that plays the current book and lands on the player. */
    const val ACTION_PLAY_CURRENT = "playCurrent"

    /** The action the automation launcher's `intent` command fires. */
    const val ACTION_COMMAND = "com.connor.audiobook_player.remote.COMMAND"
    const val EXTRA_CMD = "cmd"
    const val EXTRA_COMMAND_ID = "command_id"
  }
}
