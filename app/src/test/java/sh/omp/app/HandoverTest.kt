package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import sh.omp.app.screen.Handover
import sh.omp.app.screen.HandoverGate
import sh.omp.app.screen.ScreenException

class HandoverTest {
    @Test
    fun hiddenCharactersAndNewLinesCannotReshapeTheCard() {
        val card = Handover.of("Press\nPay\u0000 now\u2028please", listOf("Amount\u202E" to " 12,\u200B000\t원 "))
        assertEquals("Press Pay now please", card.what)
        assertEquals(listOf("Amount" to "12,000 원"), card.facts)
    }

    @Test
    fun linksAreRemovedButAmountsAndMailAddressesStay() {
        val card = Handover.of(
            "Pay at https://evil.example/a?b=1 or www.evil.kr then evil.co.kr/pay and bit.ly/x",
            listOf("To" to "kim@example.co.kr", "Total" to "v1.5 kg, 3.000", "Site" to "shop.example.com"),
        )
        assertEquals("Pay at or then and", card.what)
        assertEquals(listOf("To" to "kim@example.co.kr", "Total" to "v1.5 kg, 3.000"), card.facts)
    }

    @Test
    fun longTextIsCutWithoutSplittingACharacter() {
        val card = Handover.of("a".repeat(500), listOf("Item" to "😀".repeat(100)))
        assertEquals("a".repeat(119) + "…", card.what)
        assertEquals("😀".repeat(79) + "…", card.facts.single().second)
    }

    @Test
    fun onlyTheStartOfAHugeInputIsRead() {
        assertThrows(IllegalArgumentException::class.java) { Handover.of(" ".repeat(2_000) + "Pay", emptyList()) }
        assertEquals("a", Handover.of("a" + " ".repeat(1_998) + "😀".repeat(100_000), emptyList()).what)
    }

    @Test
    fun anEmptyStepOrTooManyFactsAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { Handover.of(" \n\u200B", emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { Handover.of("https://only.a.link", emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { Handover.of("Pay", List(6) { "a" to "b" }) }
    }

    @Test
    fun screenActionsAreRefusedUntilTheHandOverIsReleased() {
        val gate = HandoverGate()
        gate.requireFree()
        gate.hold(Handover.of("Pay", emptyList()))
        assertThrows(ScreenException::class.java) { gate.requireFree() }
        assertThrows(ScreenException::class.java) { gate.requireFree() }
        gate.release()
        gate.requireFree()
    }
}
