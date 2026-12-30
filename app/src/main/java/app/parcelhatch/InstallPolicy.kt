package app.parcelhatch

/**
 * Flag policy (spec §6.3), pure Kotlin so it is unit-tested without Android.
 *
 * Gate 0 resolves exactly two flags: `-r` and `--user current`. The hard
 * rule is what is never present: `-i`, `--originating-uri`, and `--referrer`
 * must never be passed, so the install stays shell-attributed exactly as
 * `adb install` presents it.
 */
object InstallPolicy {

    /** Arguments for `pm install-create` for a single APK of [totalBytes]. */
    fun installCreateArgs(totalBytes: Long): List<String> {
        require(totalBytes > 0) { "APK size must be positive" }
        return listOf(
            "pm", "install-create",
            "-r",
            "--user", "current",
            "-S", totalBytes.toString(),
        )
    }

    /** Arguments for `pm install-write`, streaming APK bytes on stdin. */
    fun installWriteArgs(sessionId: Int, bytes: Long): List<String> {
        require(sessionId > 0) { "session id must be positive" }
        require(bytes > 0) { "APK size must be positive" }
        // -S is mandatory when streaming from stdin: the size terminates
        // the read. The split name is generated, never a provider filename.
        return listOf(
            "pm", "install-write",
            "-S", bytes.toString(),
            sessionId.toString(),
            "base.apk",
            "-",
        )
    }

    fun installCommitArgs(sessionId: Int): List<String> =
        listOf("pm", "install-commit", sessionId.toString())

    fun installAbandonArgs(sessionId: Int): List<String> =
        listOf("pm", "install-abandon", sessionId.toString())

    /** True if [args] contains an attribution flag that must never be sent. */
    fun hasForbiddenAttributionFlag(args: List<String>): Boolean =
        args.any {
            it == "-i" ||
                it.startsWith("--installer") ||
                it.startsWith("--originating-uri") ||
                it.startsWith("--referrer")
        }

    private val SESSION_PATTERN = Regex("""created install session \[(\d+)]""")

    /** Parse the session id from `pm install-create` output, or null. */
    fun parseSessionId(createOutput: String): Int? =
        SESSION_PATTERN.find(createOutput)?.groupValues?.get(1)?.toIntOrNull()

    private val FAILURE_PATTERN = Regex("""Failure \[([A-Z_]+)]""")

    /** Extract the `INSTALL_FAILED_*` code from pm output, or null. */
    fun parseFailureCode(pmOutput: String): String? =
        FAILURE_PATTERN.find(pmOutput)?.groupValues?.get(1)
}

/**
 * Plain-English failure translation (spec §11), Gate 0 subset. Unknown
 * codes are never swallowed: the caller shows the code and the raw output.
 */
object FailureTaxonomy {

    fun plainEnglish(code: String?): String = when (code) {
        null -> "The install did not complete."
        "INSTALL_FAILED_UPDATE_INCOMPATIBLE" ->
            "Signed with a different key than the installed app. " +
                "The installed app would need to be removed first."
        "INSTALL_FAILED_VERSION_DOWNGRADE" ->
            "This APK is older than the installed version."
        "INSTALL_FAILED_INSUFFICIENT_STORAGE" ->
            "Not enough free space on the phone."
        "INSTALL_FAILED_INVALID_APK" ->
            "The file is damaged or not a real APK."
        "INSTALL_FAILED_NO_MATCHING_ABIS" ->
            "Built for a different processor type than this phone."
        "INSTALL_FAILED_OLDER_SDK" ->
            "This app needs a newer Android than this phone runs."
        "INSTALL_FAILED_DEPRECATED_SDK_VERSION" ->
            "This app is too old for this Android's install rules."
        "INSTALL_FAILED_TEST_ONLY" ->
            "This is a test-only build."
        "INSTALL_FAILED_MISSING_SPLIT" ->
            "Part of this app (a split APK) is missing."
        "INSTALL_FAILED_USER_RESTRICTED" ->
            "Blocked by device policy or a user restriction. " +
                "ParcelHatch cannot override that."
        "INSTALL_FAILED_ABORTED" ->
            "The install was cancelled."
        else -> "Install failed ($code)."
    }
}

/**
 * Basic installed-state comparison for the Gate 1 sheet. Only a found
 * installed package yields a comparison; a lookup miss is UNKNOWN, never
 * guessed as "new" — package visibility can hide installed apps and the
 * app holds no QUERY_ALL_PACKAGES (spec §5.5). Inspection truth
 * (downgrade/signature/split claims) is Gate 3.
 */
enum class InstalledStatus { UPDATE, SAME_VERSION, OLDER_THAN_INSTALLED, UNKNOWN }

object InstalledComparison {
    fun compare(candidateVersionCode: Long, installedVersionCode: Long?): InstalledStatus =
        when {
            installedVersionCode == null -> InstalledStatus.UNKNOWN
            candidateVersionCode > installedVersionCode -> InstalledStatus.UPDATE
            candidateVersionCode == installedVersionCode -> InstalledStatus.SAME_VERSION
            else -> InstalledStatus.OLDER_THAN_INSTALLED
        }

    fun stampText(status: InstalledStatus): String = when (status) {
        InstalledStatus.UPDATE -> "UPDATE"
        InstalledStatus.SAME_VERSION -> "SAME VERSION"
        InstalledStatus.OLDER_THAN_INSTALLED -> "OLDER VERSION"
        InstalledStatus.UNKNOWN -> "STATUS UNKNOWN"
    }
}
