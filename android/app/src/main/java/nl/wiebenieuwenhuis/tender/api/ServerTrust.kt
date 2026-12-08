package nl.wiebenieuwenhuis.tender.api

import android.net.Uri
import android.net.http.SslError
import nl.wiebenieuwenhuis.tender.app.ServerConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.internal.tls.OkHostnameVerifier
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSession
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * Server certificates the user chose to trust. Frigate serves port 8971 over https with a
 * certificate it makes itself, which no device trusts. The connect screen shows that
 * certificate's fingerprint and, once the user trusts it, the server keeps exactly that
 * certificate: its hosts are accepted with it and with nothing else, until the user trusts
 * another. Certificates the system trusts need nothing from here. As `ServerTrust.swift`.
 */
object ServerTrust {
    /** A certificate a server presented that the system does not trust. */
    data class Certificate(
        /** SHA-256 of the certificate (DER), lowercase hex without separators. */
        val fingerprint: String,
        /** Its name (common name). */
        val name: String,
    ) {
        /** "AB:CD:…", as browsers show a fingerprint. */
        val displayFingerprint: String get() = fingerprint.chunked(2).joinToString(":") { it.uppercase() }
    }

    /** Host (lowercased) -> the fingerprints trusted for it, for the saved servers. */
    private val byHost = ConcurrentHashMap<String, Set<String>>()

    /**
     * The last certificate each host presented that was not trusted, in this run: what the
     * connect screen offers to trust, and how an error tells a certificate problem apart.
     */
    private val refused = ConcurrentHashMap<String, Certificate>()

    /** Call when the servers change. True when anything changed. */
    fun update(servers: List<ServerConfig>): Boolean {
        val map = HashMap<String, Set<String>>()
        for (s in servers) {
            val trusted = s.trustedCertificates?.takeIf { it.isNotEmpty() } ?: continue
            for (raw in listOfNotNull(s.url, s.remoteUrl)) {
                val host = ServerConfig.normalizedUrl(raw)?.toHttpUrlOrNull()?.host?.lowercase() ?: continue
                map[host] = (map[host] ?: emptySet()) + trusted
            }
        }
        if (map == HashMap(byHost)) return false
        byHost.clear(); byHost.putAll(map)
        return true
    }

    /** The certificate `host` last presented that was not trusted, if any. */
    fun refusedCertificate(host: String): Certificate? = refused[host.lowercase()]

    /** True when `error` is a request to `url` that failed on a certificate the system does not trust. */
    fun isUntrusted(error: Throwable, url: HttpUrl): Boolean {
        val tls = generateSequence(error) { it.cause }.any { it is SSLException || it is CertificateException }
        return tls && refusedCertificate(url.host) != null
    }

    /** The fingerprints accepted for `host`: the connect screen's choice for the hosts it tests, else the saved servers'. */
    private fun accepted(host: String, choice: ClientCertificate.Choice?): Set<String> {
        val h = host.lowercase()
        if (choice != null && h in choice.hosts) return choice.trusted
        return byHost[h] ?: emptySet()
    }

    private fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }

    private fun name(cert: X509Certificate, host: String): String =
        Regex("CN=([^,]+)").find(cert.subjectX500Principal.name)?.groupValues?.get(1) ?: host

    /**
     * The system's trust first; a certificate it refuses passes only when its fingerprint is
     * trusted for the host it was made for. Without a host to go by, the system's word stands.
     */
    class TrustManager(private val system: X509TrustManager, private val choice: ClientCertificate.Choice?) : X509ExtendedTrustManager() {
        private val extended = system as? X509ExtendedTrustManager

        private fun check(chain: Array<out X509Certificate>?, host: String?, systemCheck: () -> Unit) {
            try {
                systemCheck()
                host?.let { refused.remove(it.lowercase()) }
            } catch (e: CertificateException) {
                val leaf = chain?.firstOrNull() ?: throw e
                val h = host?.lowercase() ?: throw e
                val fp = fingerprint(leaf)
                if (fp in accepted(h, choice)) { refused.remove(h); return }
                refused[h] = Certificate(fp, name(leaf, h))
                throw e
            }
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
            val host = socket?.let { ClientCertificate.hostOf(it) }
            check(chain, host) {
                if (extended != null) extended.checkServerTrusted(chain, authType, socket) else system.checkServerTrusted(chain, authType)
            }
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
            check(chain, engine?.peerHost) {
                if (extended != null) extended.checkServerTrusted(chain, authType, engine) else system.checkServerTrusted(chain, authType)
            }
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            system.checkServerTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) =
            system.checkClientTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) =
            system.checkClientTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            system.checkClientTrusted(chain, authType)

        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
    }

    /**
     * The usual host name check, or a trusted certificate: Frigate's own one is made for
     * "frigate" or its container, not for the address the app uses.
     */
    fun hostnameVerifier(choice: ClientCertificate.Choice? = null) = HostnameVerifier { host, session: SSLSession ->
        if (OkHostnameVerifier.verify(host, session)) return@HostnameVerifier true
        val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
            ?: return@HostnameVerifier false
        fingerprint(leaf) in accepted(host, choice)
    }

    /** Web views: go on only past a certificate trusted for that host. */
    fun accepts(error: SslError): Boolean {
        val cert = x509(error.certificate ?: return false) ?: return false
        val host = Uri.parse(error.url)?.host ?: return false
        return fingerprint(cert) in accepted(host, null)
    }

    private fun x509(cert: android.net.http.SslCertificate): X509Certificate? {
        if (android.os.Build.VERSION.SDK_INT >= 29) return cert.x509Certificate
        // Android 9: only in the saved state.
        val der = android.net.http.SslCertificate.saveState(cert)?.getByteArray("x509-certificate") ?: return null
        return runCatching {
            java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
        }.getOrNull()
    }
}
