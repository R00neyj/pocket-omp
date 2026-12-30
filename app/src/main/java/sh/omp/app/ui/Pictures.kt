package sh.omp.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.omp.app.acp.Attachment
import sh.omp.app.i18n.t
import java.io.File

/** The folder a conversation works in, which the paths of pictures in its replies are relative to. */
internal val LocalFolder = compositionLocalOf<File?> { null }

private const val THUMB_PX = 256
private const val PICTURE_PX = 1280

/** The pictures about to be sent, above the text. */
@Composable
internal fun Attachments(images: List<Attachment>, onRemove: (Attachment) -> Unit) {
    if (images.isEmpty()) return
    val scroll = rememberLazyListState()
    LazyRow(Modifier.fillMaxWidth().padding(top = space12).sideHint(scroll), scroll, contentPadding = PaddingValues(horizontal = space16), horizontalArrangement = Arrangement.spacedBy(space8)) {
        itemsIndexed(images, key = { _, it -> System.identityHashCode(it) }) { i, image ->
            val picture by produceState<ImageBitmap?>(null, image) { value = withContext(Dispatchers.IO) { decode(image.bytes, THUMB_PX) } }
            Box(Modifier.size(72.dp)) {
                val shape = RoundedCornerShape(8.dp)
                Box(Modifier.size(72.dp).clip(shape).background(colors.card))
                picture?.let { Image(it, t("conversation.attached", "index" to i + 1, "count" to images.size), Modifier.size(72.dp).clip(shape), contentScale = ContentScale.Crop) }
                // The mark is small, what can be pressed is not.
                Box(Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).size(40.dp).pressable({ onRemove(image) }, shape = CircleShape, role = Role.Button), Alignment.Center) {
                    Icon(Icons.Outlined.Close, t("conversation.detach"), Modifier.size(20.dp).background(colors.pane, CircleShape).padding(space4), tint = colors.ink)
                }
            }
        }
    }
}

/** A picture on this phone that a reply shows. Where there is none to read, its name stands instead. */
@Composable
internal fun Picture(path: String, alt: String, modifier: Modifier) {
    val folder = LocalFolder.current
    val picture by produceState<ImageBitmap?>(null, path, folder) {
        value = withContext(Dispatchers.IO) {
            val file = File(path).let { if (it.isAbsolute || folder == null) it else File(folder, path) }
            decode(file, PICTURE_PX)
        }
    }
    val shown = picture
    if (shown == null) Text(alt.ifEmpty { path }, modifier, style = Type.caption, color = colors.ink3)
    else Image(shown, alt.ifEmpty { path }, modifier.heightIn(max = 360.dp).clip(RoundedCornerShape(8.dp)), alignment = Alignment.TopStart, contentScale = ContentScale.Fit)
}

private fun decode(bytes: ByteArray, wanted: Int): ImageBitmap? {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sampled(size, wanted))?.asImageBitmap()
}

private fun decode(file: File, wanted: Int): ImageBitmap? {
    if (!file.isFile) return null
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, size)
    return BitmapFactory.decodeFile(file.path, sampled(size, wanted))?.asImageBitmap()
}

private fun sampled(size: BitmapFactory.Options, wanted: Int) = BitmapFactory.Options().apply {
    inSampleSize = Integer.highestOneBit((maxOf(size.outWidth, size.outHeight) / wanted).coerceAtLeast(1))
}
