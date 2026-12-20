package voice.app.adb

/** ADB import init gate (see voice.core.sync.AdbImport): the provider
 *  binds during app start, so its calls can outrun onCreate. App
 *  counts down when the graph is up; the provider waits here. */
public object AdbInitLatch {
  private val done = java.util.concurrent.CountDownLatch(1)

  public fun countDown() = done.countDown()

  /** Blocks until the graph is up (true), or times out (false) —
   *  the caller refuses the import either way. */
  public fun await(timeoutSeconds: Long = 15): Boolean =
    done.await(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
}
