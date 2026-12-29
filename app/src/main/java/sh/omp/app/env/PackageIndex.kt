package sh.omp.app.env

import sh.omp.app.i18n.say
import java.io.BufferedReader

data class DebPackage(
    val name: String,
    val version: String,
    val url: String,
    val size: Long,
    val installedKb: Long,
    val sha256: String,
    val depends: List<String>,
    val description: String,
)

class PackageIndex(packages: List<DebPackage>, private val providers: Map<String, String>) {
    private val byName = packages.associateBy { it.name }

    operator fun get(name: String): DebPackage? = byName[name] ?: providers[name]?.let(byName::get)

    fun search(query: String, limit: Int = 30): List<DebPackage> =
        byName.values.filter { query in it.name || it.description.contains(query, ignoreCase = true) }
            .sortedWith(compareBy({ it.name != query }, { !it.name.startsWith(query) }, { it.name }))
            .take(limit)

    /** Every package [roots] need, dependencies first. */
    fun closure(roots: Collection<String>): List<DebPackage> {
        val done = LinkedHashMap<String, DebPackage>()
        val visiting = HashSet<String>()
        fun visit(name: String) {
            val pkg = this[name] ?: throw InstallException(say("install.unknown", "name" to name))
            if (!visiting.add(pkg.name)) return
            pkg.depends.forEach(::visit)
            done[pkg.name] = pkg
        }
        roots.forEach(::visit)
        return done.values.toList()
    }

    /** The package [name] alone, without the virtual names it claims to provide. */
    fun only(name: String) = PackageIndex(listOfNotNull(byName[name]), emptyMap())

    /** Adds packages this index lacks. [other] cannot replace any: it is trusted less. */
    operator fun plus(other: PackageIndex) =
        PackageIndex(other.byName.values + byName.values, other.providers + providers)

    companion object {
        fun parse(reader: BufferedReader, baseUrl: String): PackageIndex {
            val packages = ArrayList<DebPackage>()
            val providers = HashMap<String, String>()
            val fields = HashMap<String, String>()
            fun names(field: String) = fields[field].orEmpty().split(',')
                .map { it.substringBefore('|').trim().substringBefore(' ').substringBefore(':') }
                .filter { it.isNotEmpty() }

            fun flush() {
                val name = fields["Package"]
                if (name != null) {
                    packages += DebPackage(
                        name = name,
                        version = fields.getValue("Version"),
                        url = baseUrl + fields.getValue("Filename").removePrefix("./"),
                        size = fields.getValue("Size").toLong(),
                        installedKb = fields["Installed-Size"]?.toLongOrNull() ?: 0,
                        sha256 = fields.getValue("SHA256").lowercase(),
                        depends = names("Pre-Depends") + names("Depends"),
                        description = fields["Description"].orEmpty(),
                    )
                    names("Provides").forEach { providers.putIfAbsent(it, name) }
                }
                fields.clear()
            }
            reader.forEachLine { line ->
                if (line.isEmpty()) flush()
                else if (line[0] != ' ') {
                    val colon = line.indexOf(": ")
                    if (colon > 0) fields[line.substring(0, colon)] = line.substring(colon + 2)
                }
            }
            flush()
            return PackageIndex(packages, providers)
        }
    }
}

class InstallException(message: String, cause: Throwable? = null) : Exception(message, cause)
