package com.example.moneybook

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

private val editZone = ZoneId.of("Asia/Seoul")
private val editTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)

@Composable
internal fun TransactionEditor(state: UiState, vm: MoneybookViewModel, detail: TransactionDetail?, close: () -> Unit) {
    val original = detail?.transaction
    val hasSettlement = detail?.hasSettlement == true
    val transfer = original == null || original.type == "TRANSFER"
    val scope = rememberCoroutineScope()
    val initialTime = remember(original?.id) {
        original?.occurredAt?.let(::localTime) ?: OffsetDateTime.now(editZone).format(editTime)
    }
    var type by rememberSaveable(original?.id) { mutableStateOf(original?.type ?: "TRANSFER") }
    var amount by rememberSaveable(original?.id) { mutableStateOf(original?.amount?.toString().orEmpty()) }
    var fee by rememberSaveable(original?.id) { mutableStateOf(original?.feeAmount?.toString().orEmpty()) }
    var date by rememberSaveable(original?.id) { mutableStateOf(initialTime) }
    var merchant by rememberSaveable(original?.id) { mutableStateOf(original?.merchant.orEmpty()) }
    var memo by rememberSaveable(original?.id) { mutableStateOf(original?.memo.orEmpty()) }
    var category by rememberSaveable(original?.id) { mutableStateOf(original?.categoryId?.toString()) }
    var payment by rememberSaveable(original?.id) { mutableStateOf(original?.paymentMethodId?.toString()) }
    var destination by rememberSaveable(original?.id) { mutableStateOf(original?.destinationPaymentMethodId?.toString()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val categories = state.categories.filter { it.type == type }.associate { it.id.toString() to it.name }.toMutableMap()
    val payments = state.payments.filter { !transfer || it.type == "ACCOUNT" || it.type == "CASH" }
        .associate { it.id.toString() to it.name }.toMutableMap()
    val destinations = state.payments.filter { it.type != "DEBIT_CARD" }
        .associate { it.id.toString() to it.name }.toMutableMap()
    if (original != null) {
        detail.paymentName?.let { payments.putIfAbsent(original.paymentMethodId.toString(), it) }
        if (original.type == type) detail.categoryName?.let { categories.putIfAbsent(original.categoryId.toString(), it) }
        detail.destinationPaymentName?.let { destinations.putIfAbsent(original.destinationPaymentMethodId.toString(), it) }
    }
    val value = amount.toLongOrNull()?.takeIf { it > 0 }
    val feeValue = if (fee.isBlank()) 0L else fee.toLongOrNull()
    val timestamp = if (original != null && date == initialTime) {
        original.occurredAt
    } else {
        runCatching { LocalDateTime.parse(date, editTime).atZone(editZone).toOffsetDateTime().toString() }.getOrNull()
    }
    val valid = value != null && timestamp != null && payment in payments &&
        if (transfer) feeValue != null && value <= Long.MAX_VALUE - feeValue &&
            payment != destination && destination in destinations
        else category in categories
    val title = when {
        original == null -> "이체 등록"
        transfer -> "이체 수정"
        else -> "거래 수정"
    }
    AlertDialog(
        onDismissRequest = { if (!saving) close() },
        title = { Text(title) },
        text = {
            Column(
                Modifier.heightIn(max = 530.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!transfer) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(type == "EXPENSE", { type = "EXPENSE"; category = null }, { Text("지출") }, enabled = !saving && !hasSettlement)
                        FilterChip(type == "INCOME", { type = "INCOME"; category = null }, { Text("수입") }, enabled = !saving && !hasSettlement)
                    }
                }
                OutlinedTextField(amount, { amount = it.filter { ch -> ch in '0'..'9' } },
                    label = { Text(if (transfer) "이체 원금 (원)" else "금액 (원)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                    enabled = !saving && !hasSettlement)
                if (transfer) {
                    OutlinedTextField(fee, { fee = it.filter { ch -> ch in '0'..'9' } },
                        label = { Text("수수료 (원)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, enabled = !saving)
                }
                OutlinedTextField(date, { date = it }, label = { Text("일시 (YYYY-MM-DD HH:mm)") },
                    isError = timestamp == null, singleLine = true, enabled = !saving)
                if (!saving) {
                    Text(if (transfer) "출금 수단" else "결제수단")
                    ReceiptChoice("선택", payment, payments) { payment = it }
                    if (transfer) {
                        Text("입금 수단")
                        ReceiptChoice("선택", destination, destinations) { destination = it }
                        if (payment != null && payment == destination) Text("출금과 입금 수단을 다르게 선택하세요.")
                        if (payments.isEmpty()) Text("출금에 사용할 현금 지갑이나 계좌를 먼저 등록하세요.")
                    } else {
                        Text("카테고리")
                        ReceiptChoice("선택", category, categories) { category = it }
                    }
                }
                if (!transfer) {
                    OutlinedTextField(merchant, { merchant = it.take(100) }, label = { Text("가맹점") }, enabled = !saving)
                }
                OutlinedTextField(memo, { memo = it.take(500) }, label = { Text("메모") }, enabled = !saving)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        dismissButton = { TextButton(close, enabled = !saving) { Text("취소") } },
        confirmButton = {
            Button(enabled = valid && !saving, onClick = {
                val confirmedAmount = value ?: return@Button
                val confirmedTime = timestamp ?: return@Button
                val confirmedPayment = payment?.toLongOrNull() ?: return@Button
                saving = true
                error = null
                scope.launch {
                    try {
                        if (transfer) {
                            vm.saveTransfer(original, TransferRequest(confirmedAmount, checkNotNull(feeValue),
                                confirmedTime, confirmedPayment, checkNotNull(destination?.toLongOrNull()), memo.ifBlank { null }))
                        } else {
                            vm.editTransaction(checkNotNull(original), TxCreate(type, confirmedAmount, confirmedTime,
                                checkNotNull(category?.toLongOrNull()), confirmedPayment, merchant.ifBlank { null }, memo.ifBlank { null }))
                        }
                        close()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: HttpException) {
                        error = if (failure.code() == 409) "다른 곳에서 변경된 거래입니다. 닫고 다시 열어 주세요."
                            else "저장하지 못했습니다. 입력값과 연결 상태를 확인하세요."
                    } catch (_: Exception) {
                        error = "저장하지 못했습니다. 연결 상태를 확인하세요."
                    } finally {
                        saving = false
                    }
                }
            }) { Text("저장") }
        }
    )
}
