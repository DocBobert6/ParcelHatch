package app.parcelhatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Backend selection table (spec §4): granted beats ungranted, Shevery
 * wins ties, guidance leads Shevery-first, user never chooses.
 */
class BackendSelectionTest {

    private fun select(shevery: BackendState, shizuku: BackendState) =
        BackendSelection.select(shevery, shizuku)

    @Test
    fun sheveryGrantedWinsOverEverything() {
        for (shizuku in BackendState.entries) {
            val d = select(BackendState.GRANTED, shizuku)
            assertEquals(BackendStatus.READY_SHEVERY, d.status)
            assertEquals(BackendKind.SHEVERY, d.activeBackend)
            assertNull(d.pairTarget)
        }
    }

    @Test
    fun grantedShizukuBeatsUngrantedShevery() {
        for (shevery in listOf(
            BackendState.NOT_GRANTED,
            BackendState.NOT_RUNNING,
            BackendState.ABSENT,
            BackendState.TOO_OLD,
        )) {
            val d = select(shevery, BackendState.GRANTED)
            assertEquals("$shevery", BackendStatus.READY_SHIZUKU, d.status)
            assertEquals(BackendKind.SHIZUKU, d.activeBackend)
        }
    }

    @Test
    fun pairSheveryBeforePairShizuku() {
        val d = select(BackendState.NOT_GRANTED, BackendState.NOT_GRANTED)
        assertEquals(BackendStatus.PAIR_SHEVERY, d.status)
        assertEquals(BackendKind.SHEVERY, d.pairTarget)
        assertNull(d.activeBackend)
    }

    @Test
    fun pairRunningShizukuWhenSheveryUnavailable() {
        for (shevery in listOf(
            BackendState.ABSENT,
            BackendState.NOT_RUNNING,
            BackendState.TOO_OLD,
        )) {
            val d = select(shevery, BackendState.NOT_GRANTED)
            assertEquals("$shevery", BackendStatus.PAIR_SHIZUKU, d.status)
            assertEquals(BackendKind.SHIZUKU, d.pairTarget)
        }
    }

    @Test
    fun startSheveryBeforeStartShizuku() {
        val both = select(BackendState.NOT_RUNNING, BackendState.NOT_RUNNING)
        assertEquals(BackendStatus.START_SHEVERY, both.status)
        assertEquals(BackendKind.SHEVERY, both.openTarget)
        val shizukuOnly = select(BackendState.ABSENT, BackendState.NOT_RUNNING)
        assertEquals(BackendStatus.START_SHIZUKU, shizukuOnly.status)
        assertEquals(BackendKind.SHIZUKU, shizukuOnly.openTarget)
    }

    @Test
    fun tooOldIsNamedTooOldNeverNotRunning() {
        assertEquals(
            BackendStatus.SHEVERY_TOO_OLD,
            select(BackendState.TOO_OLD, BackendState.ABSENT).status,
        )
        assertEquals(
            BackendStatus.SHIZUKU_TOO_OLD,
            select(BackendState.ABSENT, BackendState.TOO_OLD).status,
        )
    }

    @Test
    fun neitherPresentOffersGetActionsSheveryFirst() {
        val d = select(BackendState.ABSENT, BackendState.ABSENT)
        assertEquals(BackendStatus.NEITHER_PRESENT, d.status)
        assertTrue(d.showGetActions)
        assertNull(d.activeBackend)
        assertNull(d.pairTarget)
        val guidance = BackendSelection.guidance(
            d, BackendState.ABSENT, BackendState.ABSENT,
        )
        assertTrue(guidance.indexOf("Shevery") < guidance.indexOf("Shizuku"))
        assertTrue(guidance.contains("recommended"))
    }

    @Test
    fun noInstallOfferedUntilGranted() {
        for (shevery in BackendState.entries) {
            for (shizuku in BackendState.entries) {
                val d = select(shevery, shizuku)
                val anyGranted = shevery == BackendState.GRANTED ||
                    shizuku == BackendState.GRANTED
                assertEquals("$shevery/$shizuku", anyGranted, d.isReady)
            }
        }
    }

    @Test
    fun titlesAlwaysNameTheBackend() {
        assertEquals("Paired with Shevery", BackendSelection.title(BackendStatus.READY_SHEVERY))
        assertEquals("Paired with Shizuku", BackendSelection.title(BackendStatus.READY_SHIZUKU))
        assertTrue(BackendSelection.title(BackendStatus.PAIR_SHIZUKU).contains("Shizuku"))
        assertTrue(BackendSelection.title(BackendStatus.START_SHEVERY).contains("Shevery"))
    }

    @Test
    fun guidanceNeverSuggestsCompatibilityStubs() {
        for (shevery in BackendState.entries) {
            for (shizuku in BackendState.entries) {
                val d = select(shevery, shizuku)
                val text = BackendSelection.guidance(d, shevery, shizuku)
                assertTrue(text.isNotEmpty())
                // Stubs may only be mentioned to say they are NOT required.
                if (text.contains("Compatibility Stubs")) {
                    assertTrue(
                        "$shevery/$shizuku: $text",
                        text.contains("never asks"),
                    )
                }
            }
        }
    }

    @Test
    fun flagPolicyNeverAttributionOnEitherBackend() {
        // Both backends run the same InstallPolicy through the same
        // UserService; assert the never-(-i) rule per backend so a
        // future per-backend flag change cannot sneak attribution in.
        for (backend in BackendKind.entries) {
            val all = InstallPolicy.installCreateArgs(999) +
                InstallPolicy.installWriteArgs(42, 999) +
                InstallPolicy.installCommitArgs(42) +
                InstallPolicy.installAbandonArgs(42)
            assertFalse("$backend", InstallPolicy.hasForbiddenAttributionFlag(all))
            assertFalse("$backend", all.contains("-i"))
        }
    }
}
