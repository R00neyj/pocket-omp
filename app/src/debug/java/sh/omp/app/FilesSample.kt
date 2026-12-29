package sh.omp.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import sh.omp.app.ui.Files
import java.io.File

private val LONG = "averyveryverylongfilenamewithoutanybreak".repeat(4)

/** A project with 1,000 files, long and hidden names, and a text of 5,000 lines. */
private fun project(cache: File) = File(cache, "sample-project").also { root ->
    if (root.exists()) return@also
    File(root, "$LONG/empty").mkdirs()
    File(root, ".git").mkdirs()
    File(root, "$LONG.kt").writeText("fun main() {}\n")
    File(root, "big.txt").writeText(List(5_000) { "$it 한글과 code가 섞인 줄 " + if (it % 100 == 0) LONG.repeat(4) else "" }.joinToString("\n"))
    File(root, "binary.dat").writeBytes(ByteArray(2048))
    repeat(1_000) { File(root, "file$it.md").writeText("# $it") }
}

@Composable
fun FilesSample(name: String) {
    val cache = LocalContext.current.cacheDir
    val root = remember { project(cache) }
    Files(root, {}, if (name == "files-text") File(root, "big.txt") else root) {}
}
