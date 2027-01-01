package voice.core.ui

import java.io.File
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/** The bundled Mozilla root set parses and the trust manager built
 *  from it anchors on exactly those certificates: a bundled root
 *  validates, a certificate outside the store does not. Runs on the
 *  JVM against the real asset in the source tree. */
class TlsTrustManagerTest {

  private val bundle = File("src/main/assets/tls/mozilla-roots.pem")

  // SUN pinned: earlier Robolectric tests can register their own
  // X.509 provider in this shared JVM, and its factory parses the
  // bundle to zero certificates.
  private fun bundledCerts(): List<Certificate> =
    CertificateFactory.getInstance("X.509", "SUN").generateCertificates(bundle.inputStream()).toList()

  @Test
  fun bundleIsCurrentAndParses() {
    assertTrue(bundle.isFile, "bundle missing; run scripts/refresh-mozilla-roots.sh")
    val certs = bundledCerts()
    assertTrue(certs.size > 100, "bundle looks truncated: ${certs.size} certificates")
    val names = certs.filterIsInstance<X509Certificate>()
      .map { it.subjectX500Principal.name }
    // Roots the Android 7-era platform store lacks; refreshes keep
    // them current, so only assert the store shape, not the pins.
    assertTrue(names.any { it.contains("ISRG") })
  }

  @Test
  fun bundledRootIsTrustedAndForeignCertIsNot() {
    val certs = bundledCerts()
    val trustManager: X509TrustManager = Tls.buildTrustManager(certs)
    // A root straight from the bundle validates as the presented
    // certificate (it is in the store).
    val root = certs[0] as X509Certificate
    val authType = root.publicKey.algorithm
      .let { if (it == "EC" || it == "ECDSA") "ECDSA_EC" else "RSA" }
    trustManager.checkServerTrusted(arrayOf(root), authType)
    // A different bundled root is foreign to a manager anchored on
    // only the first: the store bounds what is trusted. (The empty
    // chain is the wrong negative case: the JVM trust manager throws
    // IllegalArgumentException there, not CertificateException.)
    val lone = Tls.buildTrustManager(listOf(root))
    val foreign = certs[1] as X509Certificate
    try {
      lone.checkServerTrusted(arrayOf(foreign), authType)
      fail("certificate outside the trust store validated")
    } catch (_: CertificateException) {
      // expected: the manager trusts exactly its own store
    }
  }
}
