package voice.core.sync

import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.OkHttpClient
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ConnectionTester's contract: one authenticated GET per probe using
 * the values passed in, success only on 2xx, and the raw HTTP status
 * line plus body, or the exception text, on failure. Nothing is
 * swallowed or sanitized.
 */
class ConnectionTestTest {

  private val tester = HttpConnectionTester(OkHttpClient())

  /** One-shot HTTP server that answers a fixed status line and body
   *  and captures the first request head. */
  private class StatusServer(
    private val statusLine: String,
    private val body: String = "",
  ) {
    val socket = ServerSocket(0)
    val connections = AtomicInteger(0)
    val requestHeads = CopyOnWriteArrayList<String>()

    @Volatile var stop = false

    val port: Int get() = socket.localPort

    val worker = thread(start = true, isDaemon = true) {
      while (!stop) {
        try {
          socket.accept().use { conn ->
            connections.incrementAndGet()
            val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
            val head = StringBuilder()
            var line = reader.readLine()
            var contentLength = 0
            while (line != null && line.isNotEmpty()) {
              head.append(line).append('\n')
              if (line.startsWith("Content-Length:", ignoreCase = true)) {
                contentLength = line.substringAfter(':').trim().toInt()
              }
              line = reader.readLine()
            }
            var remaining = contentLength
            val buf = CharArray(4096)
            while (remaining > 0) {
              val n = reader.read(buf, 0, minOf(buf.size, remaining))
              if (n < 0) break
              remaining -= n
            }
            requestHeads.add(head.toString())
            val bodyBytes = body.toByteArray(Charsets.UTF_8)
            conn.getOutputStream().write(
              ("$statusLine\r\nContent-Length: ${bodyBytes.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8),
            )
            conn.getOutputStream().write(bodyBytes)
            conn.getOutputStream().flush()
          }
        } catch (_: Exception) {
          if (stop) break
        }
      }
    }

    fun close() {
      stop = true
      runCatching { socket.close() }
    }
  }

  @Test
  fun syncTestGetsTheDatabaseWithTheEnteredCredentials() = runBlocking {
    val server = StatusServer("HTTP/1.1 200 OK", """{"db_name":"positions"}""")
    try {
      val result = tester.testSync(
        "http://127.0.0.1:${server.port}/",
        "positions",
        "audiobook",
        "pw-456-secret",
      )
      assertEquals(ConnectionTestResult.Success(200), result)
      assertEquals(1, server.requestHeads.size)
      val head = server.requestHeads[0]
      assertTrue(head.startsWith("GET /positions"), head)
      val expected = Credentials.basic("audiobook", "pw-456-secret")
      val authOk = head.contains("Authorization: " + expected)
      assertTrue(authOk, head)
    } finally {
      server.close()
    }
  }

  @Test
  fun syncTestUnauthorizedAnswersWithTheRawStatusAndBody() = runBlocking {
    val server = StatusServer(
      "HTTP/1.1 401 Unauthorized",
      """{"error":"unauthorized","reason":"Name or password is incorrect."}""",
    )
    try {
      val result = tester.testSync(
        "http://127.0.0.1:${server.port}",
        "positions",
        "audiobook",
        "wrong-password",
      )
      assertEquals(
        ConnectionTestResult.Failure(
          """HTTP 401 Unauthorized: {"error":"unauthorized","reason":"Name or password is incorrect."}""",
        ),
        result,
      )
    } finally {
      server.close()
    }
  }

  @Test
  fun onDeckTestGetsTheCatalogWithTheEnteredKey() = runBlocking {
    val server = StatusServer("HTTP/1.1 200 OK", """{"books":[]}""")
    try {
      val result = tester.testOnDeck(
        "http://127.0.0.1:${server.port}/",
        "key-789-secret",
      )
      assertEquals(ConnectionTestResult.Success(200), result)
      assertEquals(1, server.requestHeads.size)
      val head = server.requestHeads[0]
      assertTrue(head.startsWith("GET /audiobooks?location=server"), head)
      assertTrue(head.contains("x-api-key: key-789-secret"), head)
    } finally {
      server.close()
    }
  }

  @Test
  fun onDeckTestUnauthorizedAnswersWithTheRawStatusAndBody() = runBlocking {
    val server = StatusServer("HTTP/1.1 401 Unauthorized", """{"detail":"Invalid API key"}""")
    try {
      val result = tester.testOnDeck(
        "http://127.0.0.1:${server.port}",
        "wrong-key",
      )
      assertEquals(
        ConnectionTestResult.Failure(
          """HTTP 401 Unauthorized: {"detail":"Invalid API key"}""",
        ),
        result,
      )
    } finally {
      server.close()
    }
  }

  @Test
  fun unreachableServerAnswersWithTheExceptionText() = runBlocking {
    // Port 1 on loopback: nothing listens there; connect fails fast.
    val syncResult = tester.testSync("http://127.0.0.1:1", "positions", "u", "p")
    val syncFailure = syncResult as? ConnectionTestResult.Failure ?: error("expected Failure, was $syncResult")
    assertTrue(syncFailure.message.contains("Exception"), syncFailure.message)

    val apiResult = tester.testOnDeck("http://127.0.0.1:1", "key")
    val apiFailure = apiResult as? ConnectionTestResult.Failure ?: error("expected Failure, was $apiResult")
    assertTrue(apiFailure.message.contains("Exception"), apiFailure.message)
  }

  @Test
  fun invalidUrlAnswersWithTheExceptionText() = runBlocking {
    val syncResult = tester.testSync("", "positions", "u", "p")
    val syncFailure = syncResult as? ConnectionTestResult.Failure ?: error("expected Failure, was $syncResult")
    assertTrue(syncFailure.message.contains("IllegalArgumentException"), syncFailure.message)

    val apiResult = tester.testOnDeck("not a url", "key")
    val apiFailure = apiResult as? ConnectionTestResult.Failure ?: error("expected Failure, was $apiResult")
    assertTrue(apiFailure.message.contains("IllegalArgumentException"), apiFailure.message)
  }
}
