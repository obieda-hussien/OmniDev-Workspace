package com.omnidev.workspace.data.vault

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class OmniVaultTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.noBackupFilesDir, "omni-vault-v1")
    private val vault = OmniVault(context)

    @Before fun clearBefore() { folder.listFiles()?.forEach { it.delete() } }
    @After fun clearAfter() { folder.listFiles()?.forEach { it.delete() } }

    @Test fun financialRecordsUseTheirOwnEncryptedVault() {
        val finance = OmniVault.finance(context)
        val previousIds = finance.listFinanceRecords().map { it.id }.toSet()
        finance.storeFinanceRecord("Example Bank", FinanceVaultRecord.Kind.PAYMENT_CARD, "0042")
        val saved = OmniVault.finance(context).listFinanceRecords().single { it.id !in previousIds }
        try {
            assertEquals("0042", saved.lastFour)
            assertEquals(FinanceVaultRecord.Kind.PAYMENT_CARD, saved.kind)
            assertFalse(vault.listReferences().any { it.id == saved.id })
            assertFalse(vault.delete(saved.id))
            val bytes = File(context.noBackupFilesDir, "omni-finance-vault-v1/${saved.id}").readBytes()
            assertFalse(bytes.toString(Charsets.UTF_8).contains("Example Bank"))
            assertThrows(IllegalStateException::class.java) { finance.listReferences() }
        } finally {
            finance.delete(saved.id)
        }
        assertFalse(finance.listFinanceRecords().any { it.id == saved.id })
    }

    @Test fun fullCardRoundTripsThroughOnlyTheFinancialVault() {
        val finance = OmniVault.finance(context)
        val previousIds = finance.listFinanceRecords().map { it.id }.toSet()
        val card = FinanceCardDetails("4111111111111111", "Test Cardholder", "09/30", "731")
        finance.storeFinanceCard("Example Bank", card)
        val summary = finance.listFinanceRecords().single { it.id !in previousIds }
        try {
            assertEquals("1111", summary.lastFour)
            assertTrue(summary.hasCardDetails)
            val reopened = OmniVault.finance(context).readFinanceCard(summary.id)
            assertEquals(card.number, reopened.number)
            assertEquals(card.holder, reopened.holder)
            assertEquals(card.expiry, reopened.expiry)
            assertEquals(card.verificationCode, reopened.verificationCode)
            val ciphertext = File(context.noBackupFilesDir, "omni-finance-vault-v1/${summary.id}").readBytes()
            assertFalse(ciphertext.toString(Charsets.UTF_8).contains(card.number))
            assertFalse(ciphertext.toString(Charsets.UTF_8).contains(card.holder))
            assertFalse(vault.listReferences().any { it.id == summary.id })
            assertThrows(IllegalStateException::class.java) { vault.readFinanceCard(summary.id) }
        } finally {
            finance.delete(summary.id)
        }
    }

    private fun approved(ref: OmniVault.Reference): VaultAccessPolicy.Grant =
        VaultAccessPolicy.issueAfterUserConfirmation(
            VaultAccessPolicy.Scope(
                ref.id, ref.origin, VaultAccessPolicy.Operation.SIGN_IN, "request-12345"
            ),
            issuedAtMillis = 1000L
        )

    @Test fun localPersonalFieldsRoundTripWithoutExposingTheirValuesInTheList() {
        val finance = OmniVault.finance(context)
        val original = finance.listFinanceRecords().map { it.id }.toSet()
        val fields = listOf(FinanceVaultField("Account holder", "Test Person"), FinanceVaultField("Account number", "12349876"),
            FinanceVaultField("IBAN", "GB29NWBK60161331926819"))
        finance.storeFinanceFields("Test bank", FinanceVaultRecord.Kind.BANK_ACCOUNT, fields)
        val record = OmniVault.finance(context).listFinanceRecords().single { it.id !in original }
        try {
            assertEquals("9876", record.lastFour)
            assertTrue(record.hasFields)
            assertFalse(record.toString().contains(fields[2].value))
            assertEquals(fields.map { it.name to it.value },
                OmniVault.finance(context).readFinanceFields(record.id).map { it.name to it.value })
            val bytes = File(context.noBackupFilesDir, "omni-finance-vault-v1/${record.id}").readBytes()
            assertFalse(String(bytes, Charsets.ISO_8859_1).contains(fields[2].value))
        } finally {
            finance.delete(record.id)
        }
    }

    @Test fun oversizedCredentialIsClearedWithoutWritingARecord() {
        val input = CharArray(OmniVault.MAX_CREDENTIAL_CHARS + 1) { 'a' }
        assertThrows(IllegalArgumentException::class.java) {
            vault.storeFromUserInput("Example", "https://login.example.com", input)
        }
        assertTrue(input.all { it == '\u0000' })
        assertTrue(vault.listReferences().isEmpty())
    }

    @Test fun malformedCredentialIsClearedWithoutWritingARecord() {
        val input = charArrayOf('a', '\uD800')
        assertThrows(IllegalStateException::class.java) {
            vault.storeFromUserInput("Example", "https://login.example.com", input)
        }
        assertTrue(input.all { it == '\u0000' })
        assertTrue(vault.listReferences().isEmpty())
    }

    @Test fun encryptedRecordContainsNeitherPasswordNorAccountLabel() {
        val input = "test-عربي-🔒".toCharArray()
        val ref = vault.storeFromUserInput("My Secret Account", "https://login.example.com/path", input)
        assertTrue(input.all { it == '\u0000' })
        val onDisk = File(folder, ref.id).readBytes().toString(Charsets.UTF_8)
        assertFalse(onDisk.contains("test-عربي-🔒"))
        assertFalse(onDisk.contains("My Secret Account"))
        assertFalse(onDisk.contains("login.example.com"))
        assertEquals(listOf(ref), OmniVault(context).listReferences())

        var borrowed: CharArray? = null
        vault.withApprovedSecret(
            ref.id, "https://login.example.com/signin",
            VaultAccessPolicy.Operation.SIGN_IN, "request-12345", approved(ref), { 1001L }
        ) {
            borrowed = it
            assertEquals("test-عربي-🔒", String(it))
        }
        assertTrue(borrowed!!.all { it == '\u0000' })
    }

    @Test fun differentOriginAndDifferentOperationCannotUseCredential() {
        val ref = vault.storeFromUserInput("Site", "https://login.example.com", "secret".toCharArray())
        val grant = approved(ref)
        assertThrows(SecurityException::class.java) {
            vault.withApprovedSecret(
                ref.id, "https://login.example.com.evil.test",
                VaultAccessPolicy.Operation.SIGN_IN, "request-12345", grant, { 1001L }
            ) { fail("Must not receive secret") }
        }
        assertThrows(SecurityException::class.java) {
            vault.withApprovedSecret(
                ref.id, "https://login.example.com",
                VaultAccessPolicy.Operation.SEND_MESSAGE, "request-12345", grant, { 1001L }
            ) { fail("Must not receive secret") }
        }
        vault.withApprovedSecret(
            ref.id, "https://login.example.com",
            VaultAccessPolicy.Operation.SIGN_IN, "request-12345", grant, { 1001L }
        ) { assertEquals("secret", String(it)) }
        assertThrows(SecurityException::class.java) {
            vault.withApprovedSecret(
                ref.id, "https://login.example.com",
                VaultAccessPolicy.Operation.SIGN_IN, "request-12345", grant, { 1002L }
            ) { fail("One-use approval cannot replay") }
        }
    }

    @Test fun credentialApprovalCanExpireWhileReadingTheRecord() {
        val ref = vault.storeFromUserInput("Site", "https://site.example", "fixture".toCharArray())
        val grant = approved(ref)
        val times = listOf(60_999L, 61_000L).iterator()

        assertThrows(SecurityException::class.java) {
            vault.withApprovedSecret(
                ref.id, ref.origin, VaultAccessPolicy.Operation.SIGN_IN, "request-12345", grant,
                { times.next() }
            ) { fail("Expired approval must not release the credential") }
        }
        assertFalse(times.hasNext())
    }

    @Test fun modifiedEncryptedRecordIsRejectedWithoutInvokingCaller() {
        val ref = vault.storeFromUserInput("Site", "https://site.example", "secret".toCharArray())
        val file = File(folder, ref.id)
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        var invoked = false
        assertThrows(Exception::class.java) {
            vault.withApprovedSecret(
                ref.id, "https://site.example",
                VaultAccessPolicy.Operation.SIGN_IN, "request-12345", approved(ref), { 1001L }
            ) { invoked = true }
        }
        assertFalse(invoked)
    }

    @Test fun corruptRecordDoesNotBlockListingOtherCredentials() {
        val healthy = vault.storeFromUserInput("Healthy", "https://healthy.example", "safe".toCharArray())
        val damaged = vault.storeFromUserInput("Damaged", "https://damaged.example", "secret".toCharArray())
        val file = File(folder, damaged.id)
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)

        assertEquals(listOf(healthy), vault.listReferences())
        assertThrows(Exception::class.java) {
            vault.withApprovedSecret(
                damaged.id, damaged.origin, VaultAccessPolicy.Operation.SIGN_IN,
                "request-12345", approved(damaged), { 1001L }
            ) { fail("Corrupted credential must never be exposed") }
        }
        vault.withApprovedSecret(
            healthy.id, healthy.origin, VaultAccessPolicy.Operation.SIGN_IN,
            "request-12345", approved(healthy), { 1001L }
        ) { assertEquals("safe", String(it)) }
    }

    @Test fun oversizedRecordFailsClosedWithoutBlockingHealthyReferences() {
        val healthy = vault.storeFromUserInput(
            "Healthy", "https://healthy.example", "safe".toCharArray()
        )
        val oversized = vault.storeFromUserInput(
            "Oversized", "https://oversized.example", "secret".toCharArray()
        )
        File(folder, oversized.id).outputStream().use { output ->
            val chunk = ByteArray(8192) { 0x42.toByte() }
            repeat(128) { output.write(chunk) }
        }

        assertEquals(listOf(healthy), vault.listReferences())
        assertThrows(IllegalArgumentException::class.java) {
            vault.withApprovedSecret(
                oversized.id, oversized.origin, VaultAccessPolicy.Operation.SIGN_IN,
                "request-12345", approved(oversized), { 1001L }
            ) { fail("Oversized credential must never be exposed") }
        }
        vault.withApprovedSecret(
            healthy.id, healthy.origin, VaultAccessPolicy.Operation.SIGN_IN,
            "request-12345", approved(healthy), { 1001L }
        ) { assertEquals("safe", String(it)) }
    }

    @Test fun callbackFailureStillWipesBorrowedSecret() {
        val ref = vault.storeFromUserInput("Site", "https://site.example", "secret".toCharArray())
        var borrowed: CharArray? = null
        assertThrows(IllegalStateException::class.java) {
            vault.withApprovedSecret(
                ref.id, "https://site.example",
                VaultAccessPolicy.Operation.SIGN_IN, "request-12345", approved(ref), { 1001L }
            ) { borrowed = it; error("Failed consumer") }
        }
        assertTrue(borrowed!!.all { it == '\u0000' })
    }

    @Test fun deletionAndInvalidReferenceAreFailClosed() {
        val ref = vault.storeFromUserInput("Site", "https://site.example", "secret".toCharArray())
        assertTrue(vault.delete(ref.id))
        assertFalse(vault.delete(ref.id))
        assertTrue(vault.listReferences().isEmpty())
        assertThrows(Exception::class.java) {
            vault.withApprovedSecret(
                ref.id, "https://site.example",
                VaultAccessPolicy.Operation.SIGN_IN, "request-12345", approved(ref), { 1001L }
            ) { fail("Deleted credential must not be recovered") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            vault.delete("../credentials")
        }
    }
}
