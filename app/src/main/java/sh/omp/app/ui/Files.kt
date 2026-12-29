package sh.omp.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private const val MAX_VIEW = 200_000

@Composable
fun Files(root: File, onMention: (File) -> Unit) {
    var current by remember(root) { mutableStateOf(root) }
    BackHandler(current != root) { current = current.parentFile!! }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(current.relativeTo(root).path.ifEmpty { "." }, Modifier.weight(1f), style = Mono, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            if (current != root) TextButton({ current = current.parentFile!! }) { Text("위로") }
            TextButton({ onMention(current) }) { Text("대화에 넣기") }
        }
        if (current.isDirectory) Listing(current) { current = it } else FileView(current)
    }
}

@Composable
private fun Listing(directory: File, onOpen: (File) -> Unit) {
    val files by produceState<List<File>?>(null, directory) {
        value = withContext(Dispatchers.IO) { directory.listFiles().orEmpty().sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })) }
    }
    if (files?.isEmpty() == true) Muted("빈 폴더입니다.")
    LazyColumn {
        items(files.orEmpty(), key = { it.name }) { file ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(file) }.padding(vertical = 11.dp)) {
                Text(if (file.isDirectory) "${file.name}/" else file.name, Modifier.weight(1f), fontSize = 14.sp, color = if (file.isDirectory) Palette.accent else Palette.text)
                if (file.isFile) Muted(size(file.length()))
            }
        }
    }
}

@Composable
private fun FileView(file: File) {
    val text by produceState("", file) { value = withContext(Dispatchers.IO) { preview(file) } }
    SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
        if (file.extension == "md") Markdown(text)
        else Text(text, Modifier.horizontalScroll(rememberScrollState()), style = Mono, softWrap = false)
    }
}

private fun preview(file: File): String = try {
    val bytes = file.inputStream().use { input ->
        val buffer = ByteArray(minOf(file.length(), MAX_VIEW.toLong()).toInt())
        var read = 0
        while (read < buffer.size) {
            val n = input.read(buffer, read, buffer.size - read)
            if (n < 0) break
            read += n
        }
        buffer.copyOf(read)
    }
    when {
        bytes.any { it == 0.toByte() } -> "텍스트 파일이 아닙니다 (${size(file.length())})"
        file.length() > MAX_VIEW -> String(bytes).trimEnd('\uFFFD') + "\n\n… 앞부분만 표시했습니다."
        else -> String(bytes)
    }
} catch (e: IOException) {
    "파일을 열 수 없습니다: ${e.message}"
}

private fun size(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1 shl 20 -> "${bytes / 1024} KB"
    else -> "${bytes shr 20} MB"
}
