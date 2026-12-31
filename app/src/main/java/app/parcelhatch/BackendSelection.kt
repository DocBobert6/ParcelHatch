package app.parcelhatch

/**
 * Backend selection (spec §4), pure Kotlin so the whole table is
 * unit-tested without Android.
 *
 * Shevery native is the primary pairing, Shizuku legacy the secondary.
 * Selection is automatic; the user never chooses. A granted backend
 * always beats an ungranted one; Shevery wins ties. When nothing is
 * granted, guidance leads with the most useful next step: pair with a
 * running backend (Shevery first), start an installed one (Shevery
 * first), update a too-old one, or get Shevery (primary) / Shizuku
 * (secondary) when neither is present.
 */
enum class BackendKind(val displayName: String) {
    SHEVERY("Shevery"),
    SHIZUKU("Shizuku"),
}

/** Probed state of one backend, before selection. */
enum class BackendState {
    ABSENT, NOT_RUNNING, NOT_GRANTED, GRANTED, TOO_OLD, ERROR,
}

/** What the status plate shows and which actions it offers. */
enum class BackendStatus {
    CHECKING,
    READY_SHEVERY,
    READY_SHIZUKU,
    PAIR_SHEVERY,
    PAIR_SHIZUKU,
    START_SHEVERY,
    START_SHIZUKU,
    SHEVERY_TOO_OLD,
    SHIZUKU_TOO_OLD,
    NEITHER_PRESENT,
    ERROR,
}

data class BackendDecision(
    val status: BackendStatus,
    /** Backend an install would use right now, or null. */
    val activeBackend: BackendKind? = null,
    /** Backend the Pair action targets, or null. */
    val pairTarget: BackendKind? = null,
    /** Backend the Open action targets, or null. */
    val openTarget: BackendKind? = null,
    /** Show "Get Shevery" / "Get Shizuku" actions (neither present). */
    val showGetActions: Boolean = false,
) {
    val isReady: Boolean get() = activeBackend != null
}

object BackendSelection {

    fun select(shevery: BackendState, shizuku: BackendState): BackendDecision {
        // Granted beats ungranted; Shevery wins ties (spec §4).
        if (shevery == BackendState.GRANTED) {
            return BackendDecision(BackendStatus.READY_SHEVERY, BackendKind.SHEVERY)
        }
        if (shizuku == BackendState.GRANTED) {
            return BackendDecision(BackendStatus.READY_SHIZUKU, BackendKind.SHIZUKU)
        }
        // Nothing granted: pair with a running backend, Shevery first.
        if (shevery == BackendState.NOT_GRANTED) {
            return BackendDecision(
                BackendStatus.PAIR_SHEVERY,
                pairTarget = BackendKind.SHEVERY,
                openTarget = BackendKind.SHEVERY,
            )
        }
        if (shizuku == BackendState.NOT_GRANTED) {
            return BackendDecision(
                BackendStatus.PAIR_SHIZUKU,
                pairTarget = BackendKind.SHIZUKU,
                openTarget = BackendKind.SHIZUKU,
            )
        }
        // Nothing running-and-ungranted: start an installed backend,
        // Shevery first.
        if (shevery == BackendState.NOT_RUNNING) {
            return BackendDecision(
                BackendStatus.START_SHEVERY,
                openTarget = BackendKind.SHEVERY,
            )
        }
        if (shizuku == BackendState.NOT_RUNNING) {
            return BackendDecision(
                BackendStatus.START_SHIZUKU,
                openTarget = BackendKind.SHIZUKU,
            )
        }
        // A too-old backend is named as too old, never "not running"
        // (spec §4 version floor). Shevery first.
        if (shevery == BackendState.TOO_OLD) {
            return BackendDecision(
                BackendStatus.SHEVERY_TOO_OLD,
                openTarget = BackendKind.SHEVERY,
            )
        }
        if (shizuku == BackendState.TOO_OLD) {
            return BackendDecision(
                BackendStatus.SHIZUKU_TOO_OLD,
                openTarget = BackendKind.SHIZUKU,
            )
        }
        if (shevery == BackendState.ERROR || shizuku == BackendState.ERROR) {
            return BackendDecision(BackendStatus.ERROR)
        }
        // Both absent.
        return BackendDecision(
            BackendStatus.NEITHER_PRESENT,
            showGetActions = true,
        )
    }

    /** Status-plate title; always names the backend in words. */
    fun title(status: BackendStatus): String = when (status) {
        BackendStatus.CHECKING -> "Checking backends…"
        BackendStatus.READY_SHEVERY -> "Paired with Shevery"
        BackendStatus.READY_SHIZUKU -> "Paired with Shizuku"
        BackendStatus.PAIR_SHEVERY -> "Pair with Shevery"
        BackendStatus.PAIR_SHIZUKU -> "Pair with Shizuku"
        BackendStatus.START_SHEVERY -> "Shevery not running"
        BackendStatus.START_SHIZUKU -> "Shizuku not running"
        BackendStatus.SHEVERY_TOO_OLD -> "Shevery needs updating"
        BackendStatus.SHIZUKU_TOO_OLD -> "Shizuku needs updating"
        BackendStatus.NEITHER_PRESENT -> "No backend installed"
        BackendStatus.ERROR -> "Backend error"
    }

    /**
     * Plain guidance for each state (spec §3.1, §11 style). [shevery] and
     * [shizuku] are the probed states, used for the quiet secondary notes
     * (e.g. Shevery available to pair while Shizuku does the work).
     * Ready-state details with UID/protocol are composed by the caller.
     */
    fun guidance(
        decision: BackendDecision,
        shevery: BackendState,
        shizuku: BackendState,
    ): String = when (decision.status) {
        BackendStatus.CHECKING -> "Checking Shevery and Shizuku…"
        BackendStatus.READY_SHEVERY -> "Paired with Shevery."
        BackendStatus.READY_SHIZUKU -> when {
            shevery == BackendState.NOT_GRANTED ->
                "Paired with Shizuku. Shevery is also running and can be " +
                    "paired from Shevery if you prefer it."
            shevery == BackendState.TOO_OLD ->
                "Paired with Shizuku. Shevery is installed but too old " +
                    "for native pairing; updating Shevery would let " +
                    "ParcelHatch pair with it directly."
            else -> "Paired with Shizuku."
        }
        BackendStatus.PAIR_SHEVERY ->
            "Shevery is running but has not granted ParcelHatch access " +
                "yet. Tap Pair with Shevery and approve the request. " +
                "No install is offered until access is granted."
        BackendStatus.PAIR_SHIZUKU -> when {
            shevery == BackendState.TOO_OLD ->
                "Shevery is installed but too old for native pairing — " +
                    "update Shevery, or pair with Shizuku now. Shizuku is " +
                    "running but has not granted ParcelHatch access yet."
            shevery == BackendState.NOT_RUNNING ->
                "Shevery is installed but not running. Shizuku is " +
                    "running: tap Pair with Shizuku to install through " +
                    "it, or start Shevery and come back."
            else ->
                "Shizuku is running but has not granted ParcelHatch " +
                    "access yet. Tap Pair with Shizuku and approve the " +
                    "request. No install is offered until access is granted."
        }
        BackendStatus.START_SHEVERY ->
            "Shevery is installed but not running. Open Shevery, start " +
                "it, then come back — ParcelHatch rechecks on return. " +
                "After a reboot Shevery needs starting again."
        BackendStatus.START_SHIZUKU ->
            "Shizuku is installed but not running. Open Shizuku, start " +
                "it, then come back — ParcelHatch rechecks on return. " +
                "After a reboot Shizuku needs starting again."
        BackendStatus.SHEVERY_TOO_OLD ->
            "Shevery is installed but too old for native pairing. " +
                "Update Shevery, then come back. ParcelHatch never asks " +
                "you to enable Compatibility Stubs instead."
        BackendStatus.SHIZUKU_TOO_OLD ->
            "Shizuku is installed but too old for the current permission " +
                "model. Update Shizuku, then come back."
        BackendStatus.NEITHER_PRESENT ->
            "ParcelHatch installs through Shevery (recommended) or " +
                "Shizuku, and neither is installed. Get Shevery, start " +
                "it, then come back and pair. Shizuku works too if you " +
                "already use it."
        BackendStatus.ERROR ->
            "ParcelHatch could not talk to Shevery or Shizuku. Open the " +
                "one you use, check it is running, then refresh."
    }
}
