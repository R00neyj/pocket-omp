package sh.omp.app.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString

private val HASH = setOf("py", "python", "sh", "bash", "zsh", "shell", "console", "yaml", "yml", "toml", "rb", "ruby", "ini", "dockerfile", "make", "makefile")
private val SLASH = setOf(
    "js", "jsx", "ts", "tsx", "javascript", "typescript", "kt", "kts", "kotlin", "java", "c", "h", "cpp", "c++", "cs", "csharp", "go", "rs", "rust", "swift", "dart", "php", "scala", "css", "scss", "json", "jsonc", "gradle", "groovy",
)
private val DASH = setOf("sql", "lua")

private val WORDS = (
    "abstract and as async await break case catch class const continue def default defer del do done echo elif else enum esac except export extends extern false fi final finally fn for from fun func function " +
        "if impl implements import in interface internal is lambda let local loop match mod mut namespace new nil not null None object of or override package pass private protected pub public raise readonly return " +
        "sealed select self static struct super suspend switch then this throw trait True False true try type typeof undefined union unless unsafe until use using val var void when where while with yield " +
        "SELECT FROM WHERE INSERT INTO UPDATE DELETE CREATE TABLE ALTER DROP JOIN LEFT RIGHT INNER ON GROUP BY ORDER LIMIT VALUES SET AND OR NOT NULL AS"
    ).split(' ').toSet()

/** Longer code is left plain: it would be coloured anew with every word that streams in. */
private const val MAX_COLOURED = 20_000
private const val STRINGS = """"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|`(?:\\.|[^`\\])*`"""
private const val REST = """|\b\d[\w.]*\b|[A-Za-z_]\w*"""
private val AFTER_HASH = Regex("""(?<![^\s])#[^\n]*|$STRINGS$REST""")
private val AFTER_SLASH = Regex("""//[^\n]*|/\*[\s\S]*?(?:\*/|$)|$STRINGS$REST""")
private val AFTER_DASH = Regex("""--[^\n]*|$STRINGS$REST""")

/** Colours comments, strings, numbers and common keywords. A language not known here stays plain. */
internal fun highlight(text: String, language: String, colors: Colors): AnnotatedString {
    val name = language.lowercase()
    if (text.length > MAX_COLOURED) return AnnotatedString(text)
    if (name == "diff" || name == "patch") return buildAnnotatedString {
        append(text)
        var at = 0
        for (line in text.split('\n')) {
            val tint = if (line.startsWith("+")) colors.add else if (line.startsWith("-")) colors.red else if (line.startsWith("@@")) colors.ink3 else null
            if (tint != null) addStyle(SpanStyle(tint), at, at + line.length)
            at += line.length + 1
        }
    }
    val pattern = when (name) {
        in HASH -> AFTER_HASH
        in SLASH -> AFTER_SLASH
        in DASH -> AFTER_DASH
        else -> return AnnotatedString(text)
    }
    return buildAnnotatedString {
        append(text)
        for (match in pattern.findAll(text)) {
            val first = match.value[0]
            val tint = when {
                first == '"' || first == '\'' || first == '`' -> colors.add
                first == '#' || first == '/' || first == '-' -> colors.ink3
                first.isDigit() -> colors.fire
                match.value in WORDS -> colors.run
                else -> continue
            }
            addStyle(SpanStyle(tint), match.range.first, match.range.last + 1)
        }
    }
}
