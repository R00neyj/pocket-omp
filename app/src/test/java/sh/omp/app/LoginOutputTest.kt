package sh.omp.app

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.omp.app.acp.LoginOutput
import sh.omp.app.acp.LoginOutput.Message
import sh.omp.app.acp.LoginOutput.Providers
import sh.omp.app.acp.LoginOutput.Question
import sh.omp.app.acp.LoginOutput.Url

class LoginOutputTest {
    /** As printed by omp 19.8.16. */
    private val session = "Select a provider:\n\n  1. Stencil\n  2. OpenRouter\n\nEnter number (1-2): " +
        "\nOpen this URL in your browser:\nhttps://openrouter.ai/auth?a=1\nLocal shortcut (this machine only): http://localhost:1/launch\n\n" +
        "Waiting for you to finish in the browser…\nPaste the address from your browser (or the code it shows): Finishing sign-in…\n"

    @Test
    fun readsASignIn() {
        val output = LoginOutput()
        // A prompt is only recognisable once the program stops writing.
        val events = session.split(Regex("(?<=: )(?=\n|Finishing)")).flatMap(output::feed)
        assertEquals(
            listOf(
                Providers(listOf("Stencil", "OpenRouter")), Url("https://openrouter.ai/auth?a=1"),
                Message("Waiting for you to finish in the browser…"),
                Question("Paste the address from your browser (or the code it shows)"), Message("Finishing sign-in…"),
            ),
            events,
        )
    }
}
