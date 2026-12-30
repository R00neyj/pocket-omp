package sh.omp.app

import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sh.omp.app.companion.Todos

class TodosTest {
    @get:Rule val folder = TemporaryFolder()

    private var now = Instant.parse("2026-12-30T00:00:00Z")
    private val file by lazy { File(folder.root, "todos.json") }
    private fun open() = Todos(file) { now }

    @Test
    fun whatIsKeptSurvivesAReload() {
        val todos = open()
        val mail = todos.add("  send the mail  ", LocalDate.parse("2027-01-02"))
        val done = todos.done(todos.add("call").id)
        assertEquals("send the mail", mail.text)
        assertEquals(listOf(mail), open().open())
        assertEquals(listOf(done), open().recentlyDone())
        assertNull(todos.done(done!!.id))
        assertNull(todos.done("nothing"))
    }

    @Test
    fun undoPutsARemovedOneBackInItsPlace() {
        val todos = open()
        val (a, b, c) = listOf("a", "b", "c").map { todos.add(it) }
        val undo = todos.remove(b.id)
        assertEquals(listOf(a, c), open().open())
        undo()
        undo()
        assertEquals(listOf(a, b, c), open().open())
    }

    @Test
    fun doneOnesGoAfterSevenDaysOpenOnesStay() {
        val todos = open()
        val kept = todos.add("old but open")
        todos.done(todos.add("done").id)
        now += Duration.ofDays(7).minusSeconds(1)
        assertEquals(1, todos.recentlyDone().size)
        now += Duration.ofSeconds(1)
        assertEquals(emptyList<Any>(), todos.recentlyDone())
        assertEquals(listOf(kept), open().all.value)
    }

    @Test
    fun aFullListRefusesInsteadOfDroppingAndDoneOnesDoNotCount() {
        val todos = open()
        val first = todos.add("x".repeat(1000))
        assertEquals(300, first.text.length)
        repeat(199) { todos.add("t$it") }
        assertThrows(IllegalArgumentException::class.java) { todos.add("one too many") }
        assertEquals(first, todos.open().first())
        todos.done(first.id)
        todos.add("room again")
        assertEquals(200, todos.open().size)
        assertThrows(IllegalArgumentException::class.java) { todos.add("  ") }
    }
}
