package com.omnidev.workspace.data.vault

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricPrompt
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import org.json.JSONArray
import org.json.JSONObject
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.security.SecureRandom

/**
 * P11 device-only credential vault. No agent tool exposes secret reads or exports.
 *
 * Records, including labels and origins, are encrypted with an Android Keystore
 * AES-256-GCM key and stored in noBackupFilesDir. A random reference ID is the
 * only value agents may eventually receive. Reading a credential requires a
 * process-local, scoped, one-use grant issued by trusted confirmation UI.
 *
 * This is the storage and policy foundation, NOT an auto-login tool. UI approval
 * and browser integration must be implemented and tested before enabling use.
 */
class OmniVault private constructor(context: Context, private val finance: Boolean) {
    constructor(context: Context) : this(context, false)

    private val folder = File(context.applicationContext.noBackupFilesDir,
        if (finance) "omni-finance-vault-v1" else "omni-vault-v1")

    private var financeSession: ByteArray? = null
    private var financeDeadline = 0L

    @Synchronized
    internal fun lockFinance() {
        financeSession?.fill(0)
        financeSession = null
        financeDeadline = 0
    }

    @RequiresApi(30)
    internal fun authenticateFinance(
        activity: Activity,
        signal: CancellationSignal,
        title: String,
        result: (Boolean, String) -> Unit
    ) {
        check(finance)
        val envelope = AtomicFile(File(folder, "finance-key-v2"))
        val wrapping = synchronized(financeStorageLock) {
            val data = try {
                envelope.openRead().use { input -> ByteArray(60).also {
                    DataInputStream(input).readFully(it)
                    check(input.read() == -1)
                } }
            } catch (_: java.io.FileNotFoundException) {
                check(recordIds().none { readRecordVersion(it) == FINANCE_RECORD_VERSION }) {
                    "Financial vault key envelope is missing"
                }
                null
            }
            val cipher = Cipher.getInstance(CIPHER)
            val wrappingKey = keystoreKey(FINANCE_AUTH_ALIAS, create = data == null, authenticated = true)
            if (data == null) cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
            else cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(128, data, 0, 12))
            cipher to data
        }
        val (cipher, data) = wrapping
        BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build()
            .authenticate(BiometricPrompt.CryptoObject(cipher), signal, activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(auth: BiometricPrompt.AuthenticationResult) {
                        if (signal.isCanceled) return
                        try {
                            check(auth.cryptoObject?.cipher === cipher)
                            val migrationComplete = synchronized(this@OmniVault) {
                                synchronized(financeStorageLock) {
                                    val secret = if (data == null) {
                                        check(!envelope.baseFile.exists()) { "Vault initialized concurrently" }
                                        ByteArray(32).also { bytes ->
                                            try {
                                                SecureRandom().nextBytes(bytes)
                                                val wrapped = cipher.doFinal(bytes)
                                                check(folder.isDirectory || folder.mkdirs())
                                                writeAtomic(envelope, cipher.iv + wrapped)
                                            } catch (failure: Exception) {
                                                bytes.fill(0)
                                                throw failure
                                            }
                                        }
                                    } else cipher.doFinal(data, 12, 48)
                                    lockFinance()
                                    financeSession = secret
                                    financeDeadline = SystemClock.elapsedRealtime() + FINANCE_SESSION_MS
                                    try {
                                        migrateFinanceRecords().also { key() }
                                    } catch (failure: Exception) {
                                        lockFinance()
                                        throw failure
                                    }
                                }
                            }
                            result(true, if (migrationComplete) "" else
                                "Some records could not be migrated. Their encrypted data was kept.")
                        } catch (_: Exception) {
                            result(false, "Could not unlock personal records. Existing encrypted records were kept.")
                        }
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        result(false, "Unlock did not finish. Try again with your device screen lock.")
                    }
                })
    }

    private fun recordIds(): List<String> {
        if (!folder.exists()) return emptyList()
        return checkNotNull(folder.list()).map { it.removeSuffix(".bak") }.filter(::isReferenceId).distinct()
    }

    private fun readRecordVersion(id: String): Int =
        AtomicFile(File(folder, id)).openRead().use { it.read() }

    private fun migrateFinanceRecords(): Boolean {
        var complete = true
        for (id in recordIds()) {
            try {
                when (readRecordVersion(id)) {
                    FINANCE_RECORD_VERSION -> continue
                    RECORD_VERSION -> {
                        val entry = readEntry(id, legacyFinance = true)
                        try {
                            store(entry.reference.label, entry.reference.origin, entry.secret, id)
                        } finally {
                            entry.clear()
                        }
                    }
                    else -> error("Unsupported financial record version")
                }
            } catch (_: Exception) {
                // Leave unreadable ciphertext and its key available for a later retry.
                complete = false
            }
        }
        if (complete) androidKeystore().deleteEntry(FINANCE_KEY_ALIAS)
        return complete
    }

    private fun writeAtomic(file: AtomicFile, bytes: ByteArray) {
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        file.openRead().use { check(it.readBytes().contentEquals(bytes)) }
    }

    data class Reference(val id: String, val label: String, val origin: String)

    private class Entry(val reference: Reference, val secret: CharArray) {
        fun clear() = secret.fill('\u0000')
    }

    /**
     * Store a user-supplied credential. The borrowed input is cleared even on
     * validation or encryption failure. Never pass a literal model-generated
     * password or an LLM tool argument into this API.
     */
    @Synchronized
    fun storeFromUserInput(label: String, siteUrl: String, secret: CharArray): Reference {
        try {
            check(!finance)
            val origin = VaultAccessPolicy.canonicalOrigin(siteUrl)
                ?: throw IllegalArgumentException("Credential sites must have a valid HTTPS origin")
            return store(label, origin, secret)
        } finally {
            secret.fill('\u0000')
        }
    }

    @Synchronized
    internal fun storeFinanceRecord(issuer: String, kind: FinanceVaultRecord.Kind, lastFour: String) {
        check(finance)
        require(kind in setOf(FinanceVaultRecord.Kind.BANK_ACCOUNT, FinanceVaultRecord.Kind.PAYMENT_CARD))
        require(FinanceVaultRecord.isValid(issuer, lastFour))
        store(issuer, kind.name, lastFour.toCharArray())
    }

    @Synchronized
    internal fun storeFinanceCard(issuer: String, card: FinanceCardDetails) {
        check(finance)
        require(card.isValid() && FinanceVaultRecord.isValid(issuer, card.number.takeLast(4)))
        val secret = JSONObject()
            .put("number", card.number)
            .put("holder", card.holder)
            .put("expiry", card.expiry)
            .put("verificationCode", card.verificationCode)
            .toString().toCharArray()
        try {
            store(issuer, FULL_CARD_ORIGIN, secret)
        } finally {
            secret.fill('\u0000')
        }
    }

    @Synchronized
    internal fun readFinanceCard(referenceId: String): FinanceCardDetails {
        check(finance)
        val entry = readEntry(referenceId)
        return try {
            require(entry.reference.origin == FULL_CARD_ORIGIN)
            decodeFinanceCard(entry.secret)
        } finally {
            entry.clear()
        }
    }

    @Synchronized
    internal fun storeFinanceFields(label: String, kind: FinanceVaultRecord.Kind, fields: List<FinanceVaultField>) {
        check(finance)
        require(FinanceVaultFields.validLabel(label) && FinanceVaultFields.valid(kind, fields))
        val entries = JSONArray()
        fields.forEach { entries.put(JSONObject().put("name", it.name).put("value", it.value)) }
        val secret = entries.toString().toCharArray()
        try {
            store(label, FIELDS_PREFIX + kind.name, secret)
        } finally {
            secret.fill('\u0000')
        }
    }

    @Synchronized
    internal fun readFinanceFields(referenceId: String): List<FinanceVaultField> {
        check(finance)
        val entry = readEntry(referenceId)
        return try {
            decodeFinanceFields(entry)
        } finally {
            entry.clear()
        }
    }

    private fun decodeFinanceFields(entry: Entry): List<FinanceVaultField> {
        require(entry.reference.origin.startsWith(FIELDS_PREFIX))
        val kind = FinanceVaultRecord.Kind.valueOf(entry.reference.origin.removePrefix(FIELDS_PREFIX))
        val entries = JSONArray(entry.secret.concatToString())
        require(entries.length() in 1..FinanceVaultFields.MAX_FIELDS)
        return List(entries.length()) { index ->
            val field = entries.getJSONObject(index)
            FinanceVaultField(field.getString("name"), field.getString("value"))
        }.also { require(FinanceVaultFields.valid(kind, it)) }
    }

    private fun decodeFinanceCard(secret: CharArray): FinanceCardDetails {
        val card = JSONObject(secret.concatToString())
        return FinanceCardDetails(card.getString("number"), card.getString("holder"),
            card.getString("expiry"), card.getString("verificationCode")).also { require(it.isValid()) }
    }

    private fun store(label: String, origin: String, secret: CharArray, id: String = UUID.randomUUID().toString()): Reference {
        var plaintext: ByteArray? = null
        val buffer = WipingBuffer()
        var encodedSecret: ByteArray? = null
        try {
            val cleanLabel = label.trim()
            require(cleanLabel.length in 1..96)
            require(secret.size in 1..MAX_CREDENTIAL_CHARS)
            check(folder.isDirectory || folder.mkdirs()) { "Vault directory unavailable" }

            val passwordBytes = ByteArray(secret.size * 3)
            encodedSecret = passwordBytes
            val encoded = ByteBuffer.wrap(passwordBytes)
            val encoder = Charsets.UTF_8.newEncoder()
            check(encoder.encode(CharBuffer.wrap(secret), encoded, true).isUnderflow) {
                "Credential contains invalid Unicode"
            }
            check(encoder.flush(encoded).isUnderflow)
            val passwordLength = encoded.position()

            DataOutputStream(buffer).apply {
                writeByte(RECORD_VERSION)
                writeUTF(cleanLabel)
                writeUTF(origin)
                writeInt(passwordLength)
                write(passwordBytes, 0, passwordLength)
                flush()
            }
            plaintext = buffer.toByteArray()

            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(id.toByteArray(Charsets.US_ASCII))
            val ciphertext = cipher.doFinal(plaintext)
            val iv = cipher.iv
            check(iv.size == 12)

            val recordVersion = if (finance) FINANCE_RECORD_VERSION else RECORD_VERSION
            writeAtomic(AtomicFile(File(folder, id)), byteArrayOf(recordVersion.toByte(), iv.size.toByte()) + iv + ciphertext)
            return Reference(id, cleanLabel, origin)
        } finally {
            encodedSecret?.fill(0)
            plaintext?.fill(0)
            buffer.destroy()
            secret.fill('\u0000')
        }
    }

    /** Only non-secret metadata is returned to the caller. */
    @Synchronized
    fun listReferences(): List<Reference> {
        check(!finance)
        return listRecords { it.reference }
    }

    @Synchronized
    internal fun listFinanceRecords(): List<FinanceVaultRecord> {
        check(finance)
        key()
        return listRecords { entry ->
            val reference = entry.reference
            if (reference.origin.startsWith(FIELDS_PREFIX)) {
                val kind = FinanceVaultRecord.Kind.valueOf(reference.origin.removePrefix(FIELDS_PREFIX))
                val fields = decodeFinanceFields(entry)
                val suffix = if (kind == FinanceVaultRecord.Kind.BANK_ACCOUNT)
                    fields.firstOrNull { it.name == "Account number" }?.value?.takeLast(4).orEmpty()
                else ""
                return@listRecords FinanceVaultRecord(reference.id, reference.label, kind, suffix, hasFields = true)
            }
            val fullCard = reference.origin == FULL_CARD_ORIGIN
            val lastFour = if (fullCard) decodeFinanceCard(entry.secret).number.takeLast(4) else entry.secret.concatToString()
            require(FinanceVaultRecord.isValid(reference.label, lastFour))
            val kind = if (fullCard) FinanceVaultRecord.Kind.PAYMENT_CARD else FinanceVaultRecord.Kind.valueOf(reference.origin)
            FinanceVaultRecord(reference.id, reference.label, kind, lastFour, hasCardDetails = fullCard)
        }
    }

    private fun <T> listRecords(convert: (Entry) -> T): List<T> {
        val files = folder.listFiles() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && isReferenceId(it.name) }
            .mapNotNull { file ->
                // A damaged record must not prevent access to unrelated accounts.
                // Direct reads of the damaged reference still fail closed.
                runCatching {
                    val entry = readEntry(file.name)
                    try { entry.reference.label to convert(entry) } finally { entry.clear() }
                }.getOrNull()
            }
            .sortedBy { it.first }
            .map { it.second }
            .toList()
    }

    /**
     * Internal use-only boundary. The callback must never surface the credential
     * as ToolResult, AgentEvent, logs, crash data, screenshots or model context.
     * A malicious page's URL alone cannot mint a grant; the trusted UI must.
     */
    @Synchronized
    internal fun withApprovedSecret(
        referenceId: String,
        targetUrl: String,
        operation: VaultAccessPolicy.Operation,
        requestId: String,
        grant: VaultAccessPolicy.Grant,
        elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
        use: (CharArray) -> Unit
    ) {
        check(!finance)
        require(isReferenceId(referenceId))
        val requestedOrigin = VaultAccessPolicy.canonicalOrigin(targetUrl)
            ?: throw SecurityException("A valid HTTPS origin is required")
        val scope = VaultAccessPolicy.Scope(referenceId, requestedOrigin, operation, requestId)
        if (!grant.matches(scope, elapsedRealtime())) throw SecurityException("Credential approval missing or expired")

        val entry = readEntry(referenceId)
        try {
            if (entry.reference.origin != requestedOrigin) {
                throw SecurityException("Credential origin mismatch")
            }
            if (!grant.consume(scope, elapsedRealtime())) throw SecurityException("Credential approval expired or was already used")
            use(entry.secret)
        } finally {
            entry.clear()
        }
    }

    /** Removal is local and irreversible; other credentials remain intact. */
    @Synchronized
    fun delete(referenceId: String): Boolean {
        require(isReferenceId(referenceId))
        if (finance) key()
        val file = File(folder, referenceId)
        if (!file.exists()) return false
        AtomicFile(file).delete()
        return !file.exists()
    }

    private fun readEntry(referenceId: String, legacyFinance: Boolean = false): Entry {
        val recordKey = if (legacyFinance) keystoreKey(FINANCE_KEY_ALIAS, create = false) else key()
        val version = if (finance && !legacyFinance) FINANCE_RECORD_VERSION else RECORD_VERSION
        require(isReferenceId(referenceId))
        // Bound allocations before parsing untrusted/corrupt on-disk records.
        // Checking File.length alone is insufficient: files can change during a read.
        val encrypted = AtomicFile(File(folder, referenceId)).openRead().use { input ->
            val maxBytes = MAX_RECORD_BYTES + 64
            val bounded = ByteArray(maxBytes + 1)
            var count = 0
            while (count < bounded.size) {
                val read = input.read(bounded, count, bounded.size - count)
                if (read < 0) break
                if (read == 0) {
                    val single = input.read()
                    if (single < 0) break
                    bounded[count++] = single.toByte()
                } else {
                    count += read
                }
            }
            try {
                require(count in 31..maxBytes) { "Invalid vault record length" }
                bounded.copyOf(count)
            } finally {
                bounded.fill(0)
            }
        }
        var plaintext: ByteArray? = null
        try {
            require(encrypted.size in 31..(MAX_RECORD_BYTES + 64))
            require(encrypted[0].toInt() == version)
            val ivSize = encrypted[1].toInt() and 0xff
            require(ivSize == 12 && encrypted.size >= 2 + ivSize + 16)

            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(
                Cipher.DECRYPT_MODE, recordKey,
                GCMParameterSpec(128, encrypted.copyOfRange(2, 2 + ivSize))
            )
            cipher.updateAAD(referenceId.toByteArray(Charsets.US_ASCII))
            plaintext = cipher.doFinal(encrypted.copyOfRange(2 + ivSize, encrypted.size))

            return DataInputStream(ByteArrayInputStream(plaintext)).use { input ->
                require(input.readUnsignedByte() == RECORD_VERSION)
                val label = input.readUTF()
                val origin = input.readUTF()
                val secretLength = input.readInt()
                require(label.length in 1..96)
                if (!finance) require(origin == VaultAccessPolicy.canonicalOrigin(origin))
                require(secretLength in 1..MAX_SECRET_BYTES)
                require(input.available() == secretLength)
                val bytes = ByteArray(secretLength)
                try {
                    input.readFully(bytes)
                    val decoded = Charsets.UTF_8.decode(ByteBuffer.wrap(bytes))
                    val secret = CharArray(decoded.remaining())
                    decoded.get(secret)
                    if (decoded.hasArray()) decoded.array().fill('\u0000')
                    require(secret.isNotEmpty())
                    Entry(Reference(referenceId, label, origin), secret)
                } finally {
                    bytes.fill(0)
                }
            }
        } finally {
            encrypted.fill(0)
            plaintext?.fill(0)
        }
    }

    @Synchronized
    private fun key(): SecretKey {
        if (!finance) return keystoreKey(KEY_ALIAS)
        if (SystemClock.elapsedRealtime() >= financeDeadline) lockFinance()
        return SecretKeySpec(financeSession ?: throw SecurityException("Financial vault is locked"), "AES")
    }

    private fun androidKeystore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun keystoreKey(alias: String, create: Boolean = true, authenticated: Boolean = false): SecretKey {
        val keystore = androidKeystore()
        (keystore.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "Vault key is unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .apply {
                        if (authenticated) {
                            check(android.os.Build.VERSION.SDK_INT >= 30)
                            setUserAuthenticationRequired(true)
                            setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                            setInvalidatedByBiometricEnrollment(false)
                        }
                    }
                    .build()
            )
        }.generateKey()
    }

    private class WipingBuffer : ByteArrayOutputStream() {
        fun destroy() {
            buf.fill(0)
            reset()
        }
    }

    companion object {
        internal const val MAX_CREDENTIAL_CHARS = 2048
        internal fun finance(context: Context): OmniVault = OmniVault(context, true)

        private const val KEY_ALIAS = "omnidev.omnivault.credential.v1"
        private const val FIELDS_PREFIX = "FIELDS_V1_"
        private const val FULL_CARD_ORIGIN = "PAYMENT_CARD_V2"
        internal const val FINANCE_SESSION_MS = 60_000L
        private val financeStorageLock = Any()
        private const val FINANCE_AUTH_ALIAS = "omnidev.omnivault.finance.v2"
        private const val FINANCE_RECORD_VERSION = 2
        private const val FINANCE_KEY_ALIAS = "omnidev.omnivault.finance.v1"
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val RECORD_VERSION = 1
        private const val MAX_SECRET_BYTES = 8192
        private const val MAX_RECORD_BYTES = 16384
        private val REFERENCE_ID = Regex(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
        )

        private fun isReferenceId(id: String) = REFERENCE_ID.matches(id)
    }
}
