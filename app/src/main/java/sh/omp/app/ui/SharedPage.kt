package sh.omp.app.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import sh.omp.app.i18n.t

/**
 * omp's web page for guests, on a shared conversation. It is shown inside the app, whose screen the agent may not
 * press: in a browser it could answer its own requests for approval.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SharedPage(link: String, onBack: () -> Unit) = Framed(t("collab.title"), onBack) {
    var asked by remember { mutableStateOf<String?>(null) }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = object : WebViewClient() {
                    // Another address would replace the page; it is shown first and opened outside.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.url.host == Uri.parse(link).host) return false
                        asked = request.url.toString()
                        return true
                    }

                    // Without this the whole app, and every running task, ends with the page's process.
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        onBack()
                        return true
                    }
                }
                loadUrl(link)
            }
        },
        modifier = Modifier.fillMaxSize(),
        onRelease = WebView::destroy,
    )
    asked?.let { url -> LinkSheet(url) { asked = null } }
}
