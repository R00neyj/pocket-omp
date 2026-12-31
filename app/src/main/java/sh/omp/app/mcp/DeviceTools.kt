package sh.omp.app.mcp

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import sh.omp.app.App
import sh.omp.app.acp.array
import sh.omp.app.acp.bool
import sh.omp.app.acp.int
import sh.omp.app.acp.string
import sh.omp.app.env.Environment
import sh.omp.app.screen.Handover
import sh.omp.app.screen.ScreenException
import sh.omp.app.screen.ScreenService
import sh.omp.app.screen.Seen

/** What the agent can do on this phone beyond its own shell and file tools. */
class DeviceTools(private val context: Context, private val environment: Environment) {
    /** Ids belong to the latest screen_read, so calls from several conversations must not interleave. */
    private val screen = Mutex()

    val all = listOf(
        tool("screen_read", "List the visible elements of the app on the phone's screen, with ids to act on. Prefer this to screen_shot; use that when the layout or a picture matters.") {
            seen(ScreenService.active().read())
        },
        tool("screen_shot", "Take a screenshot of the phone. Pixels of the image are the coordinates screen_tap and screen_swipe take.") {
            ToolResult("Screenshot", jpeg = ScreenService.active().screenshot())
        },
        tool("screen_tap", "Tap an element by its id from the latest screen_read, or a point. Returns the screen afterwards. Send one screen call at a time, never in parallel.", {
            field("id", "integer", "Element id from screen_read")
            putJsonObject("ids") {
                put("type", "array")
                put("description", "Several ids to tap in order, for example the keys of a keypad. Faster than one call each")
                putJsonObject("items") { put("type", "integer") }
            }
            field("x", "integer", "Used with y when no id fits")
            field("y", "integer", "")
            field("long", "boolean", "Press and hold")
        }) {
            val ids = it.array("ids").map { id -> (id as JsonPrimitive).content.toInt() }
            val service = ScreenService.active()
            seen(if (ids.isNotEmpty()) service.tapAll(ids) else service.tap(it.int("id"), it.int("x"), it.int("y"), it.bool("long") == true))
        },
        tool("screen_scroll", "Scroll a list or page by itself and return everything it passed, then the screen it stopped on. Use this to read or search anything longer than the screen: one call replaces many swipes. When you know what you look for, give until and leave screens out.", {
            field("id", "integer", "An element in the list to scroll; the largest one when omitted")
            field("until", "string", "Stop as soon as this text shows")
            putJsonObject("direction") {
                put("type", "string")
                putJsonArray("enum") { add("down"); add("up") }
                put("description", "Down when omitted")
            }
            field("screens", "integer", "At most this many screens, 1 to $MOST_SCREENS; $SCREENS when omitted")
        }) {
            seen(ScreenService.active().scroll(it.int("id"), it.string("direction") == "up", it.string("until"), (it.int("screens") ?: SCREENS).coerceIn(1, MOST_SCREENS)))
        },
        tool("screen_swipe", "Drag from one point to another, for example a slider, a map or a row. To see more of a list or page use screen_scroll. Returns the screen afterwards.", {
            listOf("x1", "y1", "x2", "y2").forEach { field(it, "integer", "") }
        }, listOf("x1", "y1", "x2", "y2")) {
            seen(ScreenService.active().swipe(it.need("x1"), it.need("y1"), it.need("x2"), it.need("y2")))
        },
        tool("screen_type", "Replace the text of an input field. Returns the screen afterwards.", {
            field("id", "integer", "Field id from screen_read; the focused field when omitted")
            field("text", "string", "")
            field("submit", "boolean", "Press enter afterwards")
        }, listOf("text")) {
            seen(ScreenService.active().type(it.int("id"), it.string("text").orEmpty(), it.bool("submit") == true))
        },
        tool("screen_key", "Press a system button. Returns the screen afterwards. Do not press home to finish; call screen_done.", {
            putJsonObject("key") {
                put("type", "string")
                putJsonArray("enum") { ScreenService.KEYS.keys.forEach { add(it) } }
            }
        }, listOf("key")) { seen(ScreenService.active().key(it.string("key").orEmpty())) },
        tool("screen_done", "Call this when you need no more screen actions but have other work left, such as files, commands, a service or a long answer. Takes the control card away and brings the user back to the conversation. Not needed right before you end your turn, and never after screen_handover. Using the screen again later is fine.") {
            ToolResult("The user has the screen back. Go on with the rest; to use an app again, start with app_open.")
        },
        tool("screen_handover", "Leave a step only the user may do, such as paying, logging in or a final send, to them in the app it is in. Shows a card over that app; no screen action works afterwards until they come back, so call it last and then end your turn.", {
            field("what", "string", "What they have to do, one line in their language")
            putJsonObject("facts") {
                put("type", "array")
                put("description", "Up to 5 short things to check before doing it, such as item, amount, recipient. In their language, no links")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        field("label", "string", "")
                        field("value", "string", "")
                    }
                    putJsonArray("required") { add("label"); add("value") }
                }
            }
        }, listOf("what")) { arguments ->
            val facts = arguments.array("facts").map { fact ->
                val entry = fact as? JsonObject ?: throw IllegalArgumentException("Each fact is {label, value}")
                entry.string("label").orEmpty() to entry.string("value").orEmpty()
            }
            ToolResult(ScreenService.active().handOver(Handover.of(arguments.string("what").orEmpty(), facts)))
        },
        tool("app_list", "List the phone's launchable apps with their package names.") { ToolResult(apps()) },
        tool("app_open", "Open an app by package name. Returns the screen afterwards.", {
            field("package", "string", "")
        }, listOf("package")) { seen(ScreenService.active().open(it.string("package").orEmpty())) },
        tool("url_open", "Show a web page, such as a local dev server, in the phone's browser. Works while the omp app is in front.", {
            field("url", "string", "http or https")
        }, listOf("url")) { arguments ->
            val url = Uri.parse(arguments.string("url").orEmpty())
            require(url.scheme == "http" || url.scheme == "https") { "Only http and https URLs can be opened" }
            // The browser would cover the app the user is finishing in.
            ScreenService.requireFree()
            context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ToolResult("Asked the browser to open $url")
        },
        tool("package_search", "Search for command line tools and libraries that package_install can install.", {
            field("query", "string", "")
        }, listOf("query")) { arguments ->
            ToolResult(environment.search(arguments.string("query").orEmpty())
                .joinToString("\n") { "${it.name} ${it.version}: ${it.description}" }.ifEmpty { "No match" })
        },
        tool("package_install", "Install Termux packages into the shell environment. apt and pkg do not exist here; use this instead.", {
            putJsonObject("packages") {
                put("type", "array")
                putJsonObject("items") { put("type", "string") }
            }
        }, listOf("packages")) { arguments ->
            val names = arguments.array("packages").map { (it as JsonPrimitive).content }
            val failed = environment.install(names)
            ToolResult("Installed" + if (failed.isEmpty()) "" else "; setup scripts failed for: ${failed.joinToString()}")
        },
    )

    private fun apps(): String {
        val packages = context.packageManager
        return packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { "${it.loadLabel(packages)}: ${it.activityInfo.packageName}" }.distinct().sorted().joinToString("\n")
    }

    private fun tool(
        name: String,
        description: String,
        properties: JsonObjectBuilder.() -> Unit = {},
        required: List<String> = emptyList(),
        call: suspend (JsonObject) -> ToolResult,
    ) = phoneTool(name, description, properties, required, call = if (name != "screen_done" && (name.startsWith("screen_") || name == "app_open")) { arguments ->
        // Calls sent together arrive in any order, so only the first runs; the rest would press the wrong things.
        if (!screen.tryLock()) throw ScreenException("Not done: another screen call is still running. Send screen calls one at a time and wait for each result, or give screen_tap several ids.")
        try {
            ScreenService.requireFree()
            ScreenService.ready(context.applicationContext as App)
            ScreenService.acting(true)
            call(arguments)
        } finally {
            ScreenService.acting(false)
            screen.unlock()
        }
    } else call)

    private fun seen(screen: Seen) = ToolResult(screen.text, screen.jpeg)

    private fun JsonObjectBuilder.field(name: String, type: String, description: String) = putJsonObject(name) {
        put("type", type)
        if (description.isNotEmpty()) put("description", description)
    }

    private fun JsonObject.need(name: String) = int(name) ?: throw IllegalArgumentException("$name is required")

    private companion object {
        const val SCREENS = 10
        const val MOST_SCREENS = 30
    }
}
