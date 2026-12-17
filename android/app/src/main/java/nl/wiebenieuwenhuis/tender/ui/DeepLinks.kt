package nl.wiebenieuwenhuis.tender.ui

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.navigation.NavHostController
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.Scope
import nl.wiebenieuwenhuis.tender.app.ServerConfig
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Handles `frigate://` links, as the iOS app:
 *   frigate://add?url=http://host:8971&name=Home      add a server
 *   frigate://live | review | explore | chat | settings
 *   frigate://review?view=motion
 *   frigate://camera/<camera>[?server=<name or id>]
 *   frigate://playback/<camera>[?day=yyyy-MM-dd&review=<id>&view=timeline]
 *   frigate://event/<review id>[?server=<name or id>]
 * and Frigate web UI links on frigate.lan (any port): /review?id=<review id> opens that event,
 * /review, /explore, /settings and /chat open the section.
 */
object DeepLinks {
    /** A section at its start: a link does not land on what the section showed last. */
    private fun openSection(nav: NavHostController, route: Any) {
        selectTab(nav, route, alreadySelected = true)
        // Not on the stack before: it opened as a tab, with what it showed last; back to its start.
        nav.popBackStack(route, inclusive = false)
    }

    /** frigate://add?url=…&name=…: adds the server (it is tested on connecting). */
    fun addServer(uri: Uri) {
        val raw = uri.getQueryParameter("url") ?: return
        val base = ServerConfig.normalizedUrl(raw) ?: return
        if (AppModel.servers.any { it.url == base }) return
        AppModel.save(ServerConfig(name = uri.getQueryParameter("name") ?: Uri.parse(base).host ?: "Frigate", url = base), null)
    }

    /** The web UI hosts the app opens links for; keep in sync with the manifest. */
    private val webHosts = setOf("frigate.lan")

    /** A Frigate web UI link such as http://frigate.lan:5000/review?id=<review id>, as the frigate:// link for the same page. */
    private fun fromWebLink(uri: Uri): Uri? {
        if (uri.scheme != "http" && uri.scheme != "https") return null
        if (uri.host?.lowercase() !in webHosts) return null
        val page = uri.pathSegments.firstOrNull() ?: "live"
        val id = uri.getQueryParameter("id")
        val path = if (page == "review" && id != null) "event/$id" else page
        return Uri.parse("frigate://$path").buildUpon()
            .apply { if (page == "review" && id == null) uri.getQueryParameter("view")?.let { appendQueryParameter("view", it) } }
            .build()
    }

    suspend fun handle(link: Uri, nav: NavHostController) {
        val web = fromWebLink(link)
        val uri = web ?: link
        if (uri.scheme != "frigate") return
        val arg = uri.pathSegments.firstOrNull()
        val conn: ServerConnection? = uri.getQueryParameter("server")?.let { name ->
            // The widgets name the server by its id, which stays when it is renamed.
            AppModel.connection(name) ?: AppModel.orderedConnections.firstOrNull { it.server.name.equals(name, ignoreCase = true) }
        } ?: web?.let { _ -> AppModel.orderedConnections.firstOrNull { c -> Uri.parse(c.server.url).host.equals(link.host, ignoreCase = true) } }
            ?: (AppModel.scopeSelection as? Scope.Server)?.let { AppModel.connection(it.id) } ?: AppModel.orderedConnections.firstOrNull()

        when (uri.host) {
            "add" -> addServer(uri)
            "live" -> openSection(nav, LiveTab)
            "review" -> {
                uri.getQueryParameter("view")?.let { AppModel.pendingLink = "review:$it" }
                openSection(nav, ReviewTab)
            }
            "explore" -> openSection(nav, ExploreTab)
            "settings" -> { openSection(nav, MoreTab); nav.navigate(SettingsTab) }
            "chat" -> { openSection(nav, MoreTab); nav.navigate(ChatTab) }
            "camera" -> {
                conn ?: return; arg ?: return
                openSection(nav, LiveTab)
                nav.navigate(CameraRoute(conn.id, arg))
            }
            "playback" -> {
                conn ?: return; arg ?: return
                val day = uri.getQueryParameter("day")?.let { runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(it) }.getOrNull() }
                val cal = Calendar.getInstance().apply {
                    if (day != null) time = day
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                openSection(nav, ExploreTab)
                nav.navigate(PlaybackRoute(conn.id, arg, cal.timeInMillis, uri.getQueryParameter("review"), uri.getQueryParameter("view") == "timeline"))
            }
            "event" -> {
                conn ?: return; arg ?: return
                openSection(nav, ReviewTab)
                // Opened at launch the server is still connecting: wait for it a little.
                val client = withTimeoutOrNull(15_000) { snapshotFlow { conn.client }.filterNotNull().first() } ?: return
                val item = runCatching { client.review(arg) }.getOrElse { Log.w("Tender", "Deep link: could not load review $arg: $it"); return }
                ItemCache.put(item)
                nav.navigate(EventRoute(conn.id, item.id))
            }
        }
    }
}
