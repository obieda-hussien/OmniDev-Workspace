package com.omnidev.workspace.data.vault

/** A masked reference for local inventory. Never contains payment or login credentials. */
internal data class FinanceVaultRecord(val id: String, val issuer: String, val kind: Kind, val lastFour: String, val hasCardDetails: Boolean = false, val hasFields: Boolean = false) {
    enum class Kind(val label: String) {
        BANK_ACCOUNT("Bank account"),
        PAYMENT_CARD("Payment card"),
        ADDRESS("Address"),
        CUSTOM("Custom")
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


internal class FinanceVaultField(val name: String, val value: String)

internal object FinanceVaultFields {
    const val MAX_FIELDS = 6
    const val MAX_NAME = 32
    const val MAX_VALUE = 160
    private val account = Regex("[A-Z0-9]{4,34}")
    private val iban = Regex("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}")
    private val swift = Regex("[A-Z]{6}[A-Z0-9]{2}([A-Z0-9]{3})?")

    fun validLabel(label: String): Boolean = label.trim().length in 1..60 && label.none(Char::isISOControl)

    fun valid(kind: FinanceVaultRecord.Kind, fields: List<FinanceVaultField>): Boolean {
        if (fields.isEmpty() || fields.size > MAX_FIELDS ||
            fields.map { it.name.lowercase(java.util.Locale.ROOT) }.distinct().size != fields.size ||
            fields.any { it.name.isBlank() || it.name.length > MAX_NAME || it.name.any(Char::isISOControl) ||
                it.value.isBlank() || it.value.length > MAX_VALUE || it.value.any(Char::isISOControl) }) return false
        val encodedLength = fields.sumOf { field ->
            24 + listOf(field.name, field.value).sumOf { text -> text.length + text.count { it == '"' || it == '\\' } }
        }
        if (encodedLength > 2_040) return false
        val values = fields.associate { it.name to it.value }
        return when (kind) {
            FinanceVaultRecord.Kind.BANK_ACCOUNT -> {
                val number = values["Account number"]
                val international = values["IBAN"]
                val code = values["SWIFT / BIC"]
                !values["Account holder"].isNullOrBlank() && (number != null || international != null) &&
                    (number == null || account.matches(number)) && (international == null || iban.matches(international)) &&
                    (code == null || swift.matches(code)) &&
                    values.keys.all { it in setOf("Account holder", "Account number", "IBAN", "SWIFT / BIC") }
            }
            FinanceVaultRecord.Kind.ADDRESS -> !values["Address line 1"].isNullOrBlank() &&
                values.keys.all { it in setOf("Address line 1", "Address line 2", "City", "Postal code", "Country") }
            FinanceVaultRecord.Kind.CUSTOM -> true
            FinanceVaultRecord.Kind.PAYMENT_CARD -> false
        }
    }
}
