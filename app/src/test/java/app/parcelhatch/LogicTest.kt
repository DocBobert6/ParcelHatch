package app.parcelhatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests: flag policy (never `-i`), session/failure parsing, taxonomy. */
class LogicTest {

    @Test
    fun installCreateArgsAreExactGate0Flags() {
        assertEquals(
            listOf("pm", "install-create", "-r", "--user", "current", "-S", "12345"),
            InstallPolicy.installCreateArgs(12345),
        )
    }

    @Test
    fun noAttributionFlagIsEverEmitted() {
        val all = InstallPolicy.installCreateArgs(999) +
            InstallPolicy.installWriteArgs(42, 999) +
            InstallPolicy.installCommitArgs(42) +
            InstallPolicy.installAbandonArgs(42)
        assertFalse(InstallPolicy.hasForbiddenAttributionFlag(all))
        assertFalse(all.contains("-i"))
        assertTrue(all.none { it.startsWith("--originating-uri") })
        assertTrue(all.none { it.startsWith("--referrer") })
    }

    @Test
    fun forbiddenFlagDetectorCatchesAttribution() {
        assertTrue(InstallPolicy.hasForbiddenAttributionFlag(listOf("pm", "-i", "x")))
        assertTrue(
            InstallPolicy.hasForbiddenAttributionFlag(
                listOf("pm", "--originating-uri", "content://x")
            )
        )
        assertTrue(
            InstallPolicy.hasForbiddenAttributionFlag(listOf("pm", "--referrer", "x"))
        )
    }

    @Test
    fun installWriteStreamsWithExactSize() {
        assertEquals(
            listOf("pm", "install-write", "-S", "777", "42", "base.apk", "-"),
            InstallPolicy.installWriteArgs(42, 777),
        )
    }

    @Test
    fun sessionIdParsesFromCreateOutput() {
        assertEquals(
            1234567,
            InstallPolicy.parseSessionId("Success: created install session [1234567]\n"),
        )
        assertNull(InstallPolicy.parseSessionId("Failure [INSTALL_FAILED_INVALID_APK]"))
    }

    @Test
    fun failureCodeParsesFromCommitOutput() {
        assertEquals(
            "INSTALL_FAILED_VERSION_DOWNGRADE",
            InstallPolicy.parseFailureCode("Failure [INSTALL_FAILED_VERSION_DOWNGRADE]\n"),
        )
        assertNull(InstallPolicy.parseFailureCode("Success\n"))
    }

    @Test
    fun installedComparisonNeverGuessesNew() {
        assertEquals(
            InstalledStatus.UPDATE,
            InstalledComparison.compare(20, 10),
        )
        assertEquals(
            InstalledStatus.SAME_VERSION,
            InstalledComparison.compare(10, 10),
        )
        assertEquals(
            InstalledStatus.OLDER_THAN_INSTALLED,
            InstalledComparison.compare(5, 10),
        )
        // A lookup miss is unknown, never "new" (spec §5.5).
        assertEquals(
            InstalledStatus.UNKNOWN,
            InstalledComparison.compare(10, null),
        )
        assertEquals("STATUS UNKNOWN", InstalledComparison.stampText(InstalledStatus.UNKNOWN))
    }

    @Test
    fun taxonomyCoversKnownAndUnknownCodes() {
        assertTrue(
            FailureTaxonomy.plainEnglish("INSTALL_FAILED_INSUFFICIENT_STORAGE")
                .contains("free space")
        )
        assertTrue(
            FailureTaxonomy.plainEnglish("INSTALL_FAILED_SOMETHING_NEW")
                .contains("INSTALL_FAILED_SOMETHING_NEW")
        )
        assertTrue(FailureTaxonomy.plainEnglish(null).isNotEmpty())
    }
}
