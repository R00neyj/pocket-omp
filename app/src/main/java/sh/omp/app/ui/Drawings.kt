package sh.omp.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.LruCache
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import sh.omp.app.i18n.t

/** A picture of a formula or a diagram, its size in dp and, for a formula, how much of it hangs below the line. */
internal class Drawing(val image: ImageBitmap, val width: Float, val height: Float, val below: Float)

/** What to draw. [em] is the size of the text around it in dp, [scale] the pixels for one dp. */
internal data class Ask(val kind: String, val source: String, val ink: Int, val dark: Boolean, val em: Float, val scale: Float)

/**
 * Draws with the libraries in `assets/draw`, in one page nobody sees. What it draws was written by the agent, maybe from
 * a text with something to hide: the page can load only those files and tells the app nothing but the picture.
 */
internal object Drawings {
    private const val HOST = "draw.invalid"
    private const val MOST_SOURCE = 50_000
    private const val MOST_PIXELS = 4_000_000
    private const val KEPT_KB = 48 * 1024
    /** The first one also loads its library. */
    private const val PATIENCE_MS = 15_000L
    private const val IDLE_MS = 60_000L

    /** Null in [Kept] is what could not be drawn. */
    private class Kept(val drawing: Drawing?)

    private val kept = object : LruCache<Ask, Kept>(KEPT_KB) {
        override fun sizeOf(key: Ask, value: Kept) = 1 + (value.drawing?.image?.let { it.width * it.height / 256 } ?: 0)
    }
    private val turn = Mutex()
    private val main = Handler(Looper.getMainLooper())
    private var page: Page? = null
    private val close = Runnable { end() }

    fun known(ask: Ask): Drawing? = kept[ask]?.drawing

    fun failed(ask: Ask): Boolean = kept[ask]?.let { it.drawing == null } == true

    /** Null when it cannot be drawn: the source is shown then. */
    suspend fun draw(context: Context, ask: Ask): Drawing? = withContext(Dispatchers.Main) {
        turn.withLock {
            kept[ask]?.let { return@withLock it.drawing }
            if (ask.source.isBlank() || ask.source.length > MOST_SOURCE) return@withLock null
            main.removeCallbacks(close)
            try {
                val answer = withTimeoutOrNull(PATIENCE_MS) { (page ?: Page(context.applicationContext).also { page = it }).draw(ask) }
                // One that never ends would hold up all others.
                if (answer == null) end()
                kept.put(ask, Kept(answer?.getOrNull()))
                answer?.getOrNull()
            } finally {
                main.postDelayed(close, IDLE_MS)
            }
        }
    }

    private fun end() {
        page?.view?.destroy()
        page = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private class Page(private val context: Context) {
        private val loaded = CompletableDeferred<Unit>()
        private var id = 0
        @Volatile
        private var waiting: Pair<Int, CompletableDeferred<Result<Drawing>>>? = null

        val view: WebView = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            addJavascriptInterface(this@Page, "app")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = asset(request)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onPageFinished(view: WebView, url: String) {
                    loaded.complete(Unit)
                }

                // Without this the whole app ends with the page's process.
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    waiting?.second?.complete(Result.failure(IOException("The page ended")))
                    if (page?.view === view) end()
                    return true
                }
            }
            // It is in no window, so nothing else gives it a size.
            measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY))
            layout(0, 0, 1000, 1000)
            loadUrl("https://$HOST/index.html")
        }

        /** The files of the page. Every other request gets nothing, whatever the page's own policy lets through. */
        private fun asset(request: WebResourceRequest): WebResourceResponse {
            val name = request.url.takeIf { it.host == HOST }?.path?.removePrefix("/")
            val type = when (name) {
                "index.html" -> "text/html"
                "draw.js", "mermaid.js", "mathjax.js" -> "text/javascript"
                else -> return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
            return WebResourceResponse(type, "utf-8", context.assets.open("draw/$name"))
        }

        suspend fun draw(ask: Ask): Result<Drawing> {
            loaded.await()
            val answer = CompletableDeferred<Result<Drawing>>()
            waiting = ++id to answer
            val json = buildJsonObject {
                put("kind", ask.kind)
                put("source", ask.source)
                put("ink", "#%06X".format(ask.ink and 0xFFFFFF))
                put("dark", ask.dark)
                put("em", ask.em)
                put("scale", ask.scale)
                put("pixels", MOST_PIXELS)
            }
            view.evaluateJavascript("draw($id, $json)", null)
            return answer.await()
        }

        // Both are called on a thread of the page.
        @JavascriptInterface
        fun drawn(id: Int, width: Double, height: Double, below: Double, png: String) {
            val bytes = Base64.decode(png, Base64.DEFAULT)
            val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            answer(id, if (image == null) Result.failure(IOException("No picture")) else Result.success(Drawing(image, width.toFloat(), height.toFloat(), below.toFloat())))
        }

        @JavascriptInterface
        fun failed(id: Int, why: String) = answer(id, Result.failure(IOException(why)))

        private fun answer(id: Int, result: Result<Drawing>) {
            waiting?.takeIf { it.first == id }?.second?.complete(result)
        }
    }
}

/** The picture once there is one. While [source] still streams in, nothing half written is drawn: it waits for a rest. */
@Composable
private fun drawing(kind: String, source: String, style: TextStyle, wait: Long): Drawing? {
    val colors = colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val ask = remember(kind, source, style.fontSize, colors, density) {
        Ask(kind, source, colors.ink.toArgb(), !colors.isLight, with(density) { style.fontSize.toDp().value }, density.density)
    }
    val drawing by produceState(Drawings.known(ask), ask) {
        value = Drawings.known(ask)
        if (value == null && !Drawings.failed(ask)) {
            delay(wait)
            value = Drawings.draw(context, ask)
        }
    }
    return drawing
}

/** The id of a formula within a text, before its source. */
internal const val FORMULA = "formula:"
private const val INLINE_CONTENT = "androidx.compose.foundation.text.inlineContent"
/** A fraction hangs so low that it is centred on the line instead, or it would touch the next one. */
private const val LOW = 0.35f

/** Pictures for the formulas in [text]. One without a picture yet stays the source it was written as. */
@Composable
internal fun formulas(text: AnnotatedString, style: TextStyle): Map<String, InlineTextContent> {
    val ids = remember(text) { text.getStringAnnotations(INLINE_CONTENT, 0, text.length).map { it.item }.filter { it.startsWith(FORMULA) }.distinct() }
    if (ids.isEmpty()) return emptyMap()
    val room = LocalConfiguration.current.screenWidthDp - 72f
    val density = LocalDensity.current
    val contents = HashMap<String, InlineTextContent>()
    for (id in ids) key(id) {
        drawing("inline", id.removePrefix(FORMULA), style, 150)?.let { drawn ->
            val shrink = minOf(1f, room / drawn.width)
            val width = (drawn.width * shrink).dp
            val height = (drawn.height * shrink).dp
            val em = with(density) { style.fontSize.toDp() }
            val low = (drawn.below * shrink).dp > em * LOW
            val above = if (low) height else maxOf(1.dp, height - (drawn.below * shrink).dp)
            val place = with(density) { Placeholder(width.toSp(), above.toSp(), if (low) PlaceholderVerticalAlign.TextCenter else PlaceholderVerticalAlign.AboveBaseline) }
            contents[id] = InlineTextContent(place) {
                Image(drawn.image, id.removePrefix(FORMULA), Modifier.wrapContentHeight(Alignment.Top, unbounded = true).size(width, height), contentScale = ContentScale.FillBounds)
            }
        }
    }
    return contents
}

/** A formula on lines of its own. */
@Composable
internal fun Formula(source: String, modifier: Modifier) {
    val drawn = drawing("block", source, Type.body, 150)
    if (drawn == null) Text(source, modifier.sideScroll(), style = Type.code, softWrap = false)
    else Box(modifier.fillMaxWidth().sideScroll(), Alignment.Center) {
        Image(drawn.image, source, Modifier.padding(vertical = space4).size(drawn.width.dp, drawn.height.dp), contentScale = ContentScale.FillBounds)
    }
}

/** A wide diagram is made no smaller than this to fit; it scrolls sideways instead. */
private const val SMALLEST = 0.6f

/** A diagram with its source one press away. What cannot be drawn is shown as code. */
@Composable
internal fun Diagram(source: String, modifier: Modifier, code: @Composable () -> Unit) {
    var asCode by rememberSaveable { mutableStateOf(false) }
    var large by remember { mutableStateOf(false) }
    val find = LocalFind.current
    val drawn = drawing("diagram", source, Type.body, 500)
    val hidden = find != null && find.words.places(source, talk = true).isNotEmpty()
    if (drawn == null || hidden) return code()
    val context = LocalContext.current
    Column(modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(8.dp))) {
        Row(Modifier.fillMaxWidth().padding(start = space12), verticalAlignment = Alignment.CenterVertically) {
            Text(t("markdown.diagram"), Modifier.weight(1f), style = Type.caption, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            CompositionLocalProvider(LocalContentColor provides colors.ink3) {
                OmpIconButton(if (asCode) Icons.Outlined.AccountTree else Icons.Outlined.Code, t(if (asCode) "markdown.diagram_show" else "markdown.diagram_code"), { asCode = !asCode })
                OmpIconButton(Icons.Outlined.ContentCopy, t("markdown.copy_code"), { copy(context, source) })
            }
        }
        val inside = Modifier.padding(start = space12, end = space12, bottom = space12)
        if (asCode) Text(source, Modifier.fillMaxWidth().sideScroll().then(inside), style = Type.code, softWrap = false)
        else BoxWithConstraints(inside.fillMaxWidth(), Alignment.Center) {
            val width: Dp = maxOf(drawn.width.dp * SMALLEST, minOf(drawn.width.dp, maxWidth))
            Box(Modifier.sideScroll().pressable({ large = true }, shape = RoundedCornerShape(8.dp), role = Role.Button)) {
                Image(drawn.image, t("markdown.diagram_open"), Modifier.size(width, width * (drawn.height / drawn.width)), contentScale = ContentScale.FillBounds)
            }
        }
    }
    if (large) Large(drawn) { large = false }
}

/** The diagram over the whole screen, to pinch and drag. */
@Composable
private fun Large(drawn: Drawing, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var moved by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().background(colors.card)) {
        Image(
            drawn.image, t("markdown.diagram"),
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTransformGestures { centre, pan, change, _ ->
                    val next = (zoom * change).coerceIn(1f, 8f)
                    // The point between the fingers stays under them.
                    val from = centre - Offset(size.width / 2f, size.height / 2f)
                    val to = (moved - from) * (next / zoom) + from + pan
                    zoom = next
                    val room = Offset(size.width * next / 2, size.height * next / 2)
                    moved = if (next == 1f) Offset.Zero else Offset(to.x.coerceIn(-room.x, room.x), to.y.coerceIn(-room.y, room.y))
                }
            }.graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = moved.x
                translationY = moved.y
            }.padding(space16),
            contentScale = ContentScale.Fit,
        )
        // The button's tooltip has a box of its own around the modifier, which would swallow the alignment.
        Box(Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(space8)) { OmpIconButton(Icons.Outlined.Close, t("markdown.close"), onClose) }
    }
}
