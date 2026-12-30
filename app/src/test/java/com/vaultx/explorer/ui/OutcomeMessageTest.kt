package com.vaultx.explorer.ui

import com.vaultx.explorer.core.Failure
import com.vaultx.explorer.core.FailureReason
import com.vaultx.explorer.core.Outcome
import com.vaultx.explorer.core.TransferResult
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class OutcomeMessageTest {
    private val context = RuntimeEnvironment.getApplication()
    private val f = File("/a")
    private fun copied(done: Int, vararg failed: FailureReason) = outcomeMessage(
        context,
        Outcome.Transferred(false, TransferResult(List(done) { f }, emptyList(), failed.map { Failure(f, it) })),
    )

    @Test fun `success is one short line`() = assertEquals("2 items copied", copied(2))

    @Test fun `failures are mentioned with the reason`() = assertEquals(
        "2 items copied. 1 item couldn’t be copied. There isn’t enough free space.",
        copied(2, FailureReason.NO_SPACE),
    )

    @Test fun `total failure does not claim that anything was copied`() =
        assertEquals("1 item couldn’t be copied.", copied(0, FailureReason.OTHER))

    @Test fun `nothing done and nothing failed is explained`() =
        assertEquals("Nothing to do. The items are already here.", copied(0))
}
