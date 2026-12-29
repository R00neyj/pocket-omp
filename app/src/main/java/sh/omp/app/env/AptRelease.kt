package sh.omp.app.env

import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A signed apt `InRelease` file: when it was made and what the index files it lists must look like. */
class AptRelease private constructor(val date: Instant, private val files: Map<String, Pair<Long, String>>) {
    /** Throws unless [content] is the file listed at [path]. */
    fun check(path: String, content: ByteArray) {
        val (size, sha256) = files[path] ?: throw InstallException("서명된 목록에 $path 파일이 없어요")
        val actual = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        // An IOException: a mirror caught between two publications serves a mismatched pair for a moment.
        if (content.size.toLong() != size || actual != sha256) throw IOException("패키지 목록이 서명된 내용과 달라요")
    }

    companion object {
        private val DATE = DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss z", Locale.US)

        /**
         * Accepts [inRelease] only when one of [keys] signed it, it is of the [codename] distribution,
         * it has not expired at [now] and it is not older than [notBefore], the date of the last one accepted.
         */
        fun verify(inRelease: String, keys: List<OpenPgpKey>, codename: String, now: Instant, notBefore: Instant): AptRelease {
            val text = OpenPgp.verifyCleartext(inRelease, keys)
                ?: throw InstallException("패키지 목록의 서명이 올바르지 않아서 설치를 멈췄어요")
            val fields = HashMap<String, String>()
            val files = HashMap<String, Pair<Long, String>>()
            var section = ""
            for (line in text.lineSequence()) {
                if (line.startsWith(' ')) {
                    if (section != "SHA256") continue
                    val (hash, size, path) = line.trim().split(Regex(" +"), limit = 3)
                    files[path] = size.toLong() to hash.lowercase()
                } else {
                    section = line.substringBefore(':')
                    fields[section] = line.substringAfter(':').trim()
                }
            }
            fun time(field: String) = fields[field]?.let { ZonedDateTime.parse(it, DATE).toInstant() }

            // The same key signs Termux's other repositories.
            if (fields["Codename"] != codename) throw InstallException("다른 저장소의 패키지 목록이에요")
            val date = time("Date") ?: throw InstallException("패키지 목록에 날짜가 없어요")
            if (time("Valid-Until")?.isBefore(now) == true) throw InstallException("패키지 목록의 유효 기간이 지났어요")
            // Retried like a mismatch: a stale mirror may answer once.
            if (date < notBefore) throw IOException("전에 받은 것보다 오래된 패키지 목록이에요")
            return AptRelease(date, files)
        }
    }
}
