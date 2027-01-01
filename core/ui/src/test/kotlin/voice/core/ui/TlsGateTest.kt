package voice.core.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.security.Security
import java.security.cert.CertificateFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Android-level gate on the bundled TLS stack: API 24-28 get the
 *  Conscrypt provider and the bundled roots; API 29 and above get the
 *  platform stack and root store, unchanged (nothing inserted, nothing
 *  wired). Robolectric at each side of the threshold. */
@RunWith(AndroidJUnit4::class)
class TlsGateTest {

  private val context: Context get() = ApplicationProvider.getApplicationContext()

  @Test
  @Config(sdk = [30])
  fun api30KeepsThePlatformStack() {
    // Security is JVM-global: assert init() adds nothing, rather than
    // that the provider is globally absent (an earlier test may have
    // inserted it).
    val providerBefore = Security.getProvider("Conscrypt") != null
    Tls.init(context)
    assertEquals(false, Tls.bundledTrustInstalled)
    assertEquals(providerBefore, Security.getProvider("Conscrypt") != null)
  }

  @Test
  @Config(sdk = [24])
  fun api24WiresTheBundledStack() {
    // SUN pinned: earlier tests can register their own X.509 provider
    // in this shared JVM, and its factory parses the bundle to zero
    // certificates.
    Tls.init(context, CertificateFactory.getInstance("X.509", "SUN"))
    assertTrue(Tls.bundledTrustInstalled, "the bundled roots must be wired in on API 24")
    // The client handed to every HTTP surface carries the bundled
    // trust manager, not the system one.
    val certs = CertificateFactory.getInstance("X.509", "SUN")
      .generateCertificates(context.assets.open(Tls.ROOTS_ASSET)).toList()
    val expected = Tls.buildTrustManager(certs)
    val client = Tls.newClient()
    assertEquals(
      expected.acceptedIssuers.toSet(),
      client.x509TrustManager!!.acceptedIssuers.toSet(),
    )
  }
}
