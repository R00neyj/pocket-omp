package sh.omp.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.omp.app.sync.Problem
import sh.omp.app.sync.SyncState
import sh.omp.app.sync.SyncView
import sh.omp.app.sync.describe

class SyncToolsTest {
    @Test
    fun theAssistantHearsTheNextStep() {
        assertTrue("sync_prepare" in describe(SyncView()))
        val prepared = SyncView(SyncState(repository = "a/b"), publicKey = "ssh-ed25519 KEY")
        assertTrue("ssh-ed25519 KEY" in describe(prepared))
        assertTrue("write access" in describe(prepared.copy(problem = Problem(Problem.Kind.ReadOnly))))
        // A connected repository's key is of no use to it any more.
        assertFalse("KEY" in describe(prepared.copy(state = SyncState(repository = "a/b", connected = true))))
    }
}
