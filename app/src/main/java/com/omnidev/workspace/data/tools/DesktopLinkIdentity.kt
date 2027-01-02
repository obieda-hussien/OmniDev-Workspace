package com.omnidev.workspace.data.tools

/**
 * Which of the phone's two transport identities a paired desktop is bound to.
 *
 * The software identity came first and every pairing made before the hardware key existed is bound
 * to it. The hardware identity is the Android Keystore key: non-exportable, generated in secure
 * hardware, and created with the same peer id so a desktop that already knows this phone sees the
 * same peer with a different key rather than an unknown one.
 *
 * A peer with no marker predates the hardware key, so it is on the software identity by
 * construction rather than by guess. New pairings are written with their marker before the pairing
 * is reported as successful, so a peer can never exist without one.
 */
internal object DesktopLinkIdentity {

    const val KIND_HARDWARE = "hardware"
    const val KIND_SOFTWARE = "software"

    /** An absent or unrecognized marker means the software identity. */
    fun kindFor(recorded: String?): String =
        if (recorded == KIND_HARDWARE) KIND_HARDWARE else KIND_SOFTWARE

    /** The other identity, for the single retry that covers a pairing whose marker was not written. */
    fun other(kind: String): String =
        if (kind == KIND_HARDWARE) KIND_SOFTWARE else KIND_HARDWARE

    /** True when this peer is on the old key while a hardware key is available to move it to. */
    fun migrationPending(identityKind: String, hardwareKeyAvailable: Boolean): Boolean =
        hardwareKeyAvailable && identityKind != KIND_HARDWARE
}
