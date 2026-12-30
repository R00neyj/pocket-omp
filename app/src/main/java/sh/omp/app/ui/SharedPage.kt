package sh.omp.app.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = object : WebViewClient() {
                    // Links in the conversation would replace the page, and the app asks before opening one.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.host != Uri.parse(link).host
                }
                loadUrl(link)
            }
        },
        modifier = Modifier.fillMaxSize(),
        onRelease = WebView::destroy,
    )
}
