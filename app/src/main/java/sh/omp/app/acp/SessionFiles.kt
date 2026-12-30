package sh.omp.app.acp

import sh.omp.app.env.deleteTree
import java.io.File

private val ID = Regex("[A-Za-z0-9-]{8,}")

/**
 * Deletes what omp keeps of a conversation: `<time>_<id>.jsonl` and the folder of the same name beside it. omp can
 * only close conversations over ACP, not delete them. False if there was nothing, or something is left.
 */
internal fun deleteSessionFiles(sessions: File, id: String): Boolean {
    if (!ID.matches(id)) return false
    val kept = sessions.listFiles().orEmpty().flatMap { project ->
        project.listFiles { file -> file.name.endsWith("_$id.jsonl") || file.name.endsWith("_$id") }.orEmpty().asList()
    }
    return kept.isNotEmpty() && kept.map(::deleteTree).all { it }
}
