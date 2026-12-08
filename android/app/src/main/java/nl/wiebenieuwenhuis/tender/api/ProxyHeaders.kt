package nl.wiebenieuwenhuis.tender.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import nl.wiebenieuwenhuis.tender.app.Secrets
import nl.wiebenieuwenhuis.tender.app.ServerConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One extra HTTP header for a server. */
@Serializable
data class ProxyHeader(val id: String = UUID.randomUUID().toString(), val name: String = "", val value: String = "")

/**
 * Extra HTTP headers per server, for a proxy or tunnel in front of Frigate that lets a request
 * through only with them: Pangolin's header authentication (`Authorization: Basic …`), Cloudflare
 * Access service tokens (`CF-Access-Client-Id` and `CF-Access-Client-Secret`), and the like.
 * Encrypted with the passwords ([Secrets]) and added by [HeaderInterceptor] to every request of the
 * app's HTTP client to that server's addresses (its address and its remote address), and to no
 * other host. Frigate itself reads only a `Bearer` token from `Authorization`, so a proxy's
 * `Basic` header does not get in its way. As `ProxyHeaders` in the iOS app.
 */
object ProxyHeaders {
    /** Headers OkHttp sets itself, or that would break the connection or Frigate's sign-in. */
    private val reserved = setOf(
        "host", "content-length", "content-type", "connection", "transfer-encoding", "upgrade", "cookie",
        "keep-alive", "te", "trailer", "expect", "proxy-connection", "accept-encoding",
        "sec-websocket-key", "sec-websocket-version", "sec-websocket-extensions", "sec-websocket-protocol",
    )
    private val token = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")

    /** True for a name that can be sent, and not one OkHttp sets itself. */
    fun isValidName(name: String): Boolean = token.matches(name) && name.lowercase() !in reserved

    /** True for a value OkHttp accepts: no line breaks or other control characters. */
    fun isValidValue(value: String): Boolean = value.none { (it < ' ' && it != '\t') || it == '\u007f' }

    /** The headers as a request sends them; empty names are left out. */
    fun map(headers: List<ProxyHeader>): Map<String, String> =
        headers.filter { it.name.isNotBlank() }.associate { it.name.trim() to it.value.trim() }

    // MARK: Stored per server

    private fun account(id: String) = "$id.headers"
    private val serializer = ListSerializer(ProxyHeader.serializer())

    fun stored(id: String): List<ProxyHeader> =
        Secrets.read(account(id))?.let { runCatching { FrigateJson.decodeFromString(serializer, it) }.getOrNull() } ?: emptyList()

    /** An empty list removes them. */
    fun save(id: String, headers: List<ProxyHeader>) {
        val kept = headers.filter { it.name.isNotBlank() }
        if (kept.isEmpty()) remove(id) else Secrets.write(account(id), FrigateJson.encodeToString(serializer, kept))
    }

    fun remove(id: String) = Secrets.delete(account(id))

    // MARK: Which host gets which headers

    /** Host (lowercased) -> headers, for the saved servers. */
    private val byHost = ConcurrentHashMap<String, Map<String, String>>()

    /** Call when the servers change (`ClientCertificate.update` does). */
    fun update(servers: List<ServerConfig>) {
        val map = HashMap<String, Map<String, String>>()
        for (s in servers) {
            val headers = map(stored(s.id))
            if (headers.isEmpty()) continue
            for (raw in listOfNotNull(s.url, s.remoteUrl)) {
                ServerConfig.normalizedUrl(raw)?.toHttpUrlOrNull()?.host?.lowercase()?.let { map[it] = headers }
            }
        }
        byHost.keys.retainAll(map.keys)
        byHost.putAll(map)
    }

    /** The headers for requests to `host`: the connect screen's while it tests that host, else the saved server's. */
    fun forHost(host: String?, choice: ClientCertificate.Choice? = null): Map<String, String> {
        val h = host?.lowercase() ?: return emptyMap()
        if (choice != null && h in choice.hosts) return choice.headers
        return byHost[h] ?: emptyMap()
    }

    /** Adds the headers for each request's host. Ones the request sets itself stay as they are. */
    class HeaderInterceptor(private val choice: ClientCertificate.Choice? = null) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val headers = forHost(request.url.host, choice)
            if (headers.isEmpty()) return chain.proceed(request)
            val builder = request.newBuilder()
            for ((name, value) in headers) if (request.header(name) == null) builder.header(name, value)
            return chain.proceed(builder.build())
        }
    }
}
