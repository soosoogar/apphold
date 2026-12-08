package com.example.moneybook

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import com.google.gson.Gson
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class PendingTransaction(
    val id: String,
    val request: TxCreate? = null,
    val failure: String? = null,
    val transfer: TransferRequest? = null,
    val receipt: ReceiptConfirm? = null,
    val receiptReview: Boolean = false,
) {
    val ready get() = failure == null && !receiptReview
    val amount get() = transfer?.amount ?: receipt?.details?.amount ?: checkNotNull(request).amount
    val title get() = when {
        transfer != null -> transfer.memo ?: "이체"
        receipt != null -> receipt.details.merchant ?: "영수증"
        else -> request?.merchant ?: request?.memo ?: "수입·지출"
    }
}

data class TransactionChange(
    val id: String,
    val original: MoneyTx,
    val edit: TxCreate? = null,
    val transfer: TransferRequest? = null,
    val conflict: Boolean = false,
    val server: MoneyTx? = null,
    val failure: String? = null,
) {
    val deleting get() = edit == null && transfer == null
    val ready get() = !conflict && failure == null

    fun preview(): MoneyTx = when {
        edit != null -> original.copy(type = edit.type, amount = edit.amount, occurredAt = edit.occurredAt,
            categoryId = edit.categoryId, paymentMethodId = edit.paymentMethodId, merchant = edit.merchant, memo = edit.memo)
        transfer != null -> original.copy(amount = transfer.amount, occurredAt = transfer.occurredAt,
            paymentMethodId = transfer.fromPaymentMethodId, destinationPaymentMethodId = transfer.toPaymentMethodId,
            feeAmount = transfer.feeAmount, memo = transfer.memo)
        else -> original
    }
}

internal data class LedgerCache(
    val categories: List<Category> = emptyList(),
    val payments: List<PaymentMethod> = emptyList(),
    val transactions: List<MoneyTx> = emptyList(),
    val summary: Summary = Summary(0, 0, 0),
    val month: String = "",
    val pending: List<PendingTransaction> = emptyList(),
    val changes: List<TransactionChange> = emptyList(),
)

internal class OfflineStore(context: Context) {
    private val gson = Gson()
    private val directory = context.noBackupFilesDir
    private val server = UUID.nameUUIDFromBytes(BuildConfig.API_BASE_URL.toByteArray())
    private val session = AtomicFile(File(directory, "session-$server.json"))
    private val keyAlias = "moneybook-offline-session"

    private data class Session(val memberId: Long, val ledgerId: Long, val nickname: String, val token: String,
                               val refreshToken: String? = null)

    fun session(): AuthResponse? {
        val saved = read(session, Session::class.java) ?: return null
        val token = runCatching { decrypt(saved.token) }.getOrDefault("")
        val refresh = saved.refreshToken?.let { runCatching { decrypt(it) }.getOrNull() }
        return AuthResponse(token, saved.memberId, saved.ledgerId, saved.nickname, refresh)
    }

    fun saveSession(auth: AuthResponse) {
        write(session, Session(auth.memberId, auth.ledgerId, auth.nickname, encrypt(auth.accessToken),
            auth.refreshToken?.let(::encrypt)))
    }

    fun clearSession() = session.delete()

    fun ledger(auth: AuthResponse): LedgerCache = read(file(auth), LedgerCache::class.java) ?: LedgerCache()

    fun saveLedger(auth: AuthResponse, cache: LedgerCache) = write(file(auth), cache)

    private fun file(auth: AuthResponse) =
        AtomicFile(File(directory, "ledger-$server-${auth.memberId}-${auth.ledgerId}.json"))

    private fun <T> read(file: AtomicFile, type: Class<T>): T? = try {
        file.openRead().bufferedReader().use { gson.fromJson(it, type) }
    } catch (_: FileNotFoundException) {
        null
    }

    private fun write(file: AtomicFile, data: Any) {
        val output = file.startWrite()
        try {
            output.write(gson.toJson(data).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (keys.getKey(keyAlias, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(
                    keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
                generateKey()
            }
    }

    private fun encrypt(token: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encoded = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(encoded, Base64.NO_WRAP)
    }

    private fun decrypt(token: String): String {
        val bytes = Base64.decode(token, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
    }
}
