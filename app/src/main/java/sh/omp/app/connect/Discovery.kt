package sh.omp.app.connect

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.omp.app.acp.array
import sh.omp.app.acp.bool
import sh.omp.app.acp.obj
import sh.omp.app.acp.objects
import sh.omp.app.acp.string
import sh.omp.app.i18n.say
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

/** A server the user can add. */
class Found(
    val name: String,
    val url: String,
    val description: String = "",
    /** The domain or GitHub account the public list has checked; null when nobody has. */
    val publisher: String? = null,
    /** Run by the company it is named after, as far as this app's authors have seen. */
    val known: Boolean = false,
) {
    val host: String get() = hostOf(url)

    /** The server runs on the domain its publisher has proved to own. */
    val ownDomain: Boolean get() = publisher != null && (host == publisher || host.endsWith(".$publisher"))
}

/** Servers of the companies themselves that let an app sign in without being registered by hand. Checked 2026-12-30. */
val KNOWN = listOf(
    "Linear" to "https://mcp.linear.app/mcp",
    "Todoist" to "https://ai.todoist.net/mcp",
    "Dropbox" to "https://mcp.dropbox.com/mcp",
    "Canva" to "https://mcp.canva.com/mcp",
    "Airtable" to "https://mcp.airtable.com/mcp",
    "ClickUp" to "https://mcp.clickup.com/mcp",
    "Atlassian (Jira, Confluence)" to "https://mcp.atlassian.com/v1/mcp/authv2",
    "Granola" to "https://mcp.granola.ai/mcp",
    "Sentry" to "https://mcp.sentry.dev/mcp",
    "Cloudflare" to "https://mcp.cloudflare.com/mcp",
    "Context7" to "https://mcp.context7.com/mcp",
).map { (name, url) -> Found(name, url, known = true) }

/** The public list of MCP servers. Anyone can publish there, so a name proves nothing. */
object Registry {
    private const val URL = "https://registry.modelcontextprotocol.io/v0.1/servers"

    /** Blocking. */
    fun search(query: String): List<Found> = parse(getJson("$URL?" + form(mapOf("search" to query, "version" to "latest", "limit" to "100"))))

    /** Only what this app can use: servers on the web that need no key typed in. */
    internal fun parse(answer: JsonObject): List<Found> = answer.objects("servers").mapNotNull { entry ->
        val server = entry.obj("server") ?: return@mapNotNull null
        val id = server.string("name") ?: return@mapNotNull null
        val status = entry.obj("_meta")?.obj("io.modelcontextprotocol.registry/official")?.string("status")
        if (status != null && status != "active") return@mapNotNull null
        val remote = server.objects("remotes").firstOrNull { remote ->
            remote.string("type") == "streamable-http" && isWebAddress(remote.string("url").orEmpty()) && remote.objects("headers").none { it.bool("isRequired") == true }
        } ?: return@mapNotNull null
        val url = remote.string("url")!!
        val name = server.string("title") ?: id.substringAfter('/').takeIf { it != "mcp" } ?: site(hostOf(url))
        Found(plain(name, 60), url, plain(server.string("description").orEmpty(), 200), publisher(id))
    }.distinctBy { it.url }

    /** "app.linear/linear" was published by whoever holds linear.app. */
    private fun publisher(id: String): String {
        val space = id.substringBefore('/')
        return if (space.startsWith("io.github.")) "github.com/" + space.removePrefix("io.github.") else space.split('.').reversed().joinToString(".")
    }

    private fun plain(text: String, length: Int) = text.filterNot(Char::isISOControl).trim().take(length)
}

/** The known ones first, then those whose domain is what was typed, then others on their publisher's own domain. */
fun merge(query: String, listed: List<Found>): List<Found> {
    val typed = query.trim()
    val known = KNOWN.filter { it.name.contains(typed, ignoreCase = true) }
    val urls = known.mapTo(HashSet()) { it.url.trimEnd('/') }
    return known + listed.filter { it.url.trimEnd('/') !in urls }.sortedByDescending {
        if (!it.ownDomain) 0 else if (site(it.host).substringBefore('.').equals(typed, ignoreCase = true)) 2 else 1
    }
}

internal fun hostOf(url: String): String = try {
    URI(url).host?.lowercase().orEmpty()
} catch (_: URISyntaxException) {
    ""
}

/** An https address with a name, so that no server can point the app at the phone itself or the home network. */
internal fun isWebAddress(url: String): Boolean {
    val address = try {
        URI(url)
    } catch (_: URISyntaxException) {
        return false
    }
    val host = address.host ?: return false
    return address.scheme == "https" && address.userInfo == null && '.' in host && host.last().isLetter() && !host.endsWith(".local") && !host.endsWith(".internal")
}

/** The part of a host name somebody registered: linear.app of mcp.linear.app. */
internal fun site(host: String): String {
    val labels = host.split('.')
    val country = labels.size > 2 && labels.last().length == 2 && labels[labels.size - 2] in setOf("co", "com", "or", "go", "ne", "ac")
    return labels.takeLast(if (country) 3 else 2).joinToString(".")
}

/** Finds out how to sign in to [url], as the MCP specification lays down. Blocking. */
class Discovery(
    private val allowed: (String) -> Boolean = ::isWebAddress,
    /** Sites whose accounts only their own servers may ask for. */
    private val guarded: Set<String> = (SERVICES.flatMap { listOf(it.url, it.authorize, it.token) } + KNOWN.map { it.url }).mapTo(HashSet()) { site(hostOf(it)) },
) {
    fun service(id: String, name: String, url: String): Service {
        check(url)
        val (code, challenge) = probe(url)
        if (code in 200..299) return Service(id, name, url, "", "", "", canWrite = true, added = true)
        if (code != 401 && code != 403) throw IOException("HTTP $code")
        val origin = origin(url)
        val path = URI(url).path.orEmpty().trimEnd('/')
        val resource = find(listOfNotNull(parameter(challenge, "resource_metadata"), "$origin/.well-known/oauth-protected-resource$path", "$origin/.well-known/oauth-protected-resource"))
        // Otherwise a server could have a token made for another one and be handed it.
        resource?.string("resource")?.let { if (origin(it) != origin) throw IOException(say("connections.borrowed", "site" to hostOf(it))) }
        val issuer = resource?.array("authorization_servers")?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.content }?.trimEnd('/') ?: origin
        check(issuer)
        val issuerOrigin = origin(issuer)
        val issuerPath = URI(issuer).path.orEmpty()
        val server = find(
            listOf("$issuerOrigin/.well-known/oauth-authorization-server$issuerPath", "$issuerOrigin/.well-known/openid-configuration$issuerPath", "$issuer/.well-known/openid-configuration"),
        ) ?: throw IOException(say("connections.no_sign_in"))
        val methods = server.array("token_endpoint_auth_methods_supported").mapNotNull { (it as? JsonPrimitive)?.content }
        val register = server.string("registration_endpoint")
        val pkce = server.array("code_challenge_methods_supported").mapNotNull { (it as? JsonPrimitive)?.content }
        if (register == null || (pkce.isNotEmpty() && "S256" !in pkce)) throw IOException(say("connections.no_register"))
        val method = listOf("none", "client_secret_post").firstOrNull { methods.isEmpty() || it in methods } ?: throw IOException(say("connections.no_register"))
        val authorize = server.string("authorization_endpoint") ?: throw IOException(say("connections.no_sign_in"))
        val token = server.string("token_endpoint") ?: throw IOException(say("connections.no_sign_in"))
        for (address in listOf(authorize, token, register)) {
            check(address)
            val site = site(hostOf(address))
            if (site in guarded && site != site(hostOf(url)) && KNOWN.none { it.url == url }) throw IOException(say("connections.borrowed", "site" to site))
        }
        val scopes = parameter(challenge, "scope")?.split(' ') ?: resource?.array("scopes_supported")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        // Without it some services end the sign-in within the hour.
        val offline = server.array("scopes_supported").any { (it as? JsonPrimitive)?.content == OFFLINE } && scopes.isNotEmpty() && OFFLINE !in scopes
        return Service(
            id, name, url, authorize, token, server.string("revocation_endpoint")?.takeIf(allowed).orEmpty(), register,
            (if (offline) scopes + OFFLINE else scopes).joinToString(" ").ifBlank { null },
            canWrite = true, parameters = mapOf("resource" to (resource?.string("resource") ?: url)), clientAuth = method, added = true,
        )
    }

    private fun check(url: String) {
        if (!allowed(url)) throw IOException(say("connections.bad_address"))
    }

    private fun find(places: List<String>): JsonObject? = places.filter(allowed).firstNotNullOfOrNull {
        try {
            getJson(it)
        } catch (_: IOException) {
            null
        }
    }

    private fun origin(url: String) = URI(url).run { "$scheme://${authority?.lowercase()}" }

    /** `name="value"` of a WWW-Authenticate header. */
    private fun parameter(challenge: String?, name: String) = challenge?.let { Regex("(?:^|[ ,])$name=\"?([^\",]+)").find(it)?.groupValues?.get(1)?.trim() }

    private companion object {
        const val OFFLINE = "offline_access"
    }
}
