package nl.wiebenieuwenhuis.tender.api

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nl.wiebenieuwenhuis.tender.app.Secrets
import nl.wiebenieuwenhuis.tender.app.ServerConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Sign-in on the login page of a proxy in front of Frigate (Authentik, Authelia, oauth2-proxy,
 * Pomerium, Cloudflare Access), as on iOS: the page opens in the app ([ProxyLoginDialog]) and the
 * cookies the proxy sets stay in the web cookie store, which every request of the app uses
 * ([WebCookieJar]). A copy is kept in encrypted storage, so cookies without an expiry date come
 * back after the app was closed.
 */
object ProxyLogin {
    /** Frigate's own sign-in cookie, which is not the proxy's. */
    private const val FRIGATE_COOKIE = "frigate_token"

    private val manager: CookieManager get() = CookieManager.getInstance()

    @Serializable
    private data class Saved(val cookies: Map<String, String> = emptyMap(), val visited: List<String> = emptyList())

    private fun account(id: String) = "$id.proxyCookies"

    /** The server's addresses, as URLs for the cookie store. */
    fun urls(server: ServerConfig): List<String> = listOfNotNull(server.url, server.remoteUrl)
        .mapNotNull { ServerConfig.normalizedUrl(it) }

    /** The proxy's cookies for `url` as a Cookie header, Frigate's own left out; null without any. */
    fun cookies(url: String): String? = runCatching { manager.getCookie(url) }.getOrNull()
        ?.split(";")?.map { it.trim() }
        ?.filter { it.isNotEmpty() && !it.startsWith("$FRIGATE_COOKIE=") }
        ?.takeIf { it.isNotEmpty() }?.joinToString("; ")

    fun isSignedIn(urls: List<String>): Boolean = urls.any { cookies(it) != null }

    /** Call when the servers change ([ClientCertificate.update] does). */
    fun update(servers: List<ServerConfig>) = restore(servers)

    /**
     * Keeps the server's cookies as they are now, and the hosts the login page went through
     * (the identity provider's), which signing out clears too.
     */
    fun save(server: ServerConfig, visited: Collection<String> = emptyList()) {
        if (server.webLogin != true) return
        val old = load(server.id)
        val saved = Saved(
            cookies = urls(server).mapNotNull { url -> cookies(url)?.let { url to it } }.toMap(),
            visited = (old.visited + visited).distinct(),
        )
        if (saved.cookies.isEmpty() && saved.visited.isEmpty()) return
        Secrets.write(account(server.id), Json.encodeToString(saved))
    }

    private fun load(id: String): Saved =
        Secrets.read(account(id))?.let { runCatching { Json.decodeFromString<Saved>(it) }.getOrNull() } ?: Saved()

    /** Puts saved cookies back where the store has none of that name (after the app was closed). */
    fun restore(servers: List<ServerConfig>) {
        for (server in servers) {
            if (server.webLogin != true) continue
            for ((url, header) in load(server.id).cookies) {
                val present = cookies(url)?.split("; ")?.map { it.substringBefore('=') }?.toSet() ?: emptySet()
                for (pair in header.split("; ")) {
                    if (pair.substringBefore('=') !in present) manager.setCookie(url, "$pair; path=/")
                }
            }
        }
        manager.flush()
    }

    /** Forgets the sign-in: the proxy's cookies, the identity provider's, and the saved copy. */
    fun signOut(server: ServerConfig, extraUrls: Collection<String> = emptyList()) {
        val saved = load(server.id)
        for (url in (urls(server) + extraUrls + saved.visited).distinct()) expire(url)
        manager.flush()
        Secrets.delete(account(server.id))
    }

    /** Expires every cookie for `url`, also ones set for a parent domain. */
    private fun expire(url: String) {
        val host = url.toHttpUrlOrNull()?.host ?: return
        val names = runCatching { manager.getCookie(url) }.getOrNull()?.split(";")
            ?.map { it.trim().substringBefore('=') }?.filter { it.isNotEmpty() && it != FRIGATE_COOKIE } ?: return
        val labels = host.split('.')
        val domains = listOf<String?>(null) + (0 until (labels.size - 1).coerceAtLeast(0)).map { "." + labels.drop(it).joinToString(".") }
        for (name in names) for (domain in domains) {
            manager.setCookie(url, "$name=; Max-Age=0; path=/" + (domain?.let { "; domain=$it" } ?: ""))
        }
    }

    /**
     * Frigate answers through the proxy, with the cookies in the store: its version, or its own
     * sign-in refused (Frigate's login, after the proxy's, follows when testing).
     */
    suspend fun frigateAnswers(base: HttpUrl, http: OkHttpClient = Http.client): Boolean = withContext(Dispatchers.IO) {
        val url = base.newBuilder().addPathSegment("api").addPathSegment("version").build()
        runCatching {
            Http.withTimeout(10, http).newCall(Request.Builder().url(url).build()).execute().use { res ->
                !FrigateClient.isLoginPage(res, url) && (res.code == 401 ||
                    res.code == 200 && res.body.string().trim().firstOrNull()?.isDigit() == true)
            }
        }.getOrDefault(false)
    }
}
