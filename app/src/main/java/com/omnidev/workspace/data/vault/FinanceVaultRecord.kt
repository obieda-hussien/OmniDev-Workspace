package com.omnidev.workspace.data.vault

/** A masked reference for local inventory. Never contains payment or login credentials. */
internal data class FinanceVaultRecord(val id: String, val issuer: String, val kind: Kind, val lastFour: String, val hasCardDetails: Boolean = false) {
    enum class Kind(val label: String) {
        BANK_ACCOUNT("Bank account"),
        PAYMENT_CARD("Payment card")
    }

    companion object {
        private val issuerName = Regex("""[\p{L}\p{M}][\p{L}\p{M} .&'’\-]{0,59}""")
        private val suffix = Regex("[0-9]{4}")

        fun isValid(issuer: String, lastFour: CharSequence): Boolean =
            issuerName.matches(issuer.trim()) && suffix.matches(lastFour)
    }
}

/** User-entered payment data for the local financial vault. */
internal class FinanceCardDetails(
    val number: String,
    val holder: String,
    val expiry: String,
    val verificationCode: String
) {
    fun isValid(): Boolean = number.length in 12..19 && number.all { it in '0'..'9' } &&
        holder.length in 1..100 && holder.isNotBlank() && holder.none { it.isISOControl() } &&
        EXPIRY.matches(expiry) && verificationCode.length in 3..4 && verificationCode.all { it in '0'..'9' }

    private companion object {
        val EXPIRY = Regex("(0[1-9]|1[0-2])/[0-9]{2}")
    }
}
