package nl.wiebenieuwenhuis.tender.ui.servers

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.CertificateWebViewClient
import nl.wiebenieuwenhuis.tender.api.Http
import nl.wiebenieuwenhuis.tender.api.ProxyHeaders
import nl.wiebenieuwenhuis.tender.api.ProxyLogin
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * The login page of the proxy in front of Frigate, as in a browser ([ProxyLogin]). Once the page is
 * back at the server's address and Frigate answers through the proxy, it closes by itself.
 * `done` gets the hosts the page went through when signed in, null when cancelled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProxyLoginDialog(address: HttpUrl, http: OkHttpClient = Http.client, done: (visited: Set<String>?) -> Unit) {
    val scope = rememberCoroutineScope()
    var web by remember { mutableStateOf<WebView?>(null) }
    var host by remember { mutableStateOf<String?>(null) }
    var secure by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(true) }
    var checking by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    val visited = remember { mutableSetOf<String>() }
    val background = MaterialTheme.colorScheme.background.toArgb()
    DisposableEffect(Unit) { onDispose { web?.destroy() } }

    fun check() {
        if (finished || checking) return
        checking = true
        scope.launch {
            CookieManager.getInstance().flush()
            if (ProxyLogin.frigateAnswers(address, http) && !finished) {
                finished = true
                done(visited)
            }
            checking = false
        }
    }

    Dialog(
        onDismissRequest = { done(null) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler { if (web?.canGoBack() == true) web?.goBack() else done(null) }
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { done(null) }) { Icon(Icons.Filled.Close, stringResource(R.string.cancel)) }
                    },
                    title = {
                        Column {
                            Text(stringResource(R.string.sign_in), style = MaterialTheme.typography.titleMedium)
                            host?.let {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (secure) Icons.Filled.Lock else Icons.Filled.LockOpen, null, Modifier.size(12.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.width(4.dp))
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    },
                )
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            setBackgroundColor(background)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : CertificateWebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false
                                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                    loading = true
                                    show(url)
                                }
                                override fun onPageFinished(view: WebView, url: String?) {
                                    loading = false
                                    show(url)
                                    // Back at the server's address after the login: see whether Frigate answers now.
                                    if (android.net.Uri.parse(url ?: "").host.equals(address.host, ignoreCase = true)) check()
                                }
                                private fun show(url: String?) {
                                    val uri = android.net.Uri.parse(url ?: return)
                                    host = uri.host
                                    secure = uri.scheme == "https"
                                    uri.host?.let { h -> uri.scheme?.let { s -> visited.add("$s://$h" + if (uri.port > 0) ":${uri.port}" else "") } }
                                }
                            }
                            // Extra headers (a tunnel's token) go with the page itself; the page's own requests can't carry them.
                            loadUrl(address.toString(), ProxyHeaders.forHost(address.host))
                            web = this
                        }
                    },
                )
                if (loading || checking) CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }
}
