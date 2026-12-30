package sh.omp.app.companion

/** With [item] back at [at], or at the end when the list got shorter; unchanged when one that is [same] is there. */
internal fun <T> List<T>.putBack(at: Int, item: T, same: (T) -> Boolean): List<T> =
    if (any(same)) this else toMutableList().also { it.add(at.coerceAtMost(size), item) }
