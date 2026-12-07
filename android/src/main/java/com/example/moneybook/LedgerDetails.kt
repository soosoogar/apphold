package com.example.moneybook

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.io.IOException
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun PaymentBalances(payments: List<PaymentMethod>, canWrite: Boolean, close: () -> Unit, add: () -> Unit,
                             edit: (PaymentMethod) -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("결제수단별 잔액") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (payments.isEmpty()) Text("등록한 결제수단이 없습니다.")
                payments.forEach { method ->
                    Text(method.name, style = MaterialTheme.typography.titleMedium)
                    if (method.type == "DEBIT_CARD") {
                        val account = payments.firstOrNull { it.id == method.linkedAccountId }
                        Text("체크카드 · ${account?.name ?: "연결 계좌 미설정"}")
                        account?.let { Text("연결 계좌 잔액 · ${won(it.balance)}") }
                    } else {
                        val label = if (method.type == "CREDIT_CARD") "사용액" else "잔액"
                        Text("${paymentTypes[method.type] ?: method.type} · $label ${won(method.balance)}")
                    }
                    if (canWrite) TextButton(onClick = { edit(method) }) { Text("${method.name} 편집") }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                }
            }
        },
        confirmButton = { if (canWrite) Button(onClick = add) { Text("결제수단 추가") } },
        dismissButton = { TextButton(onClick = close) { Text("닫기") } }
    )
}

private val displayTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
private val seoul = ZoneId.of("Asia/Seoul")
internal fun localTime(timestamp: String): String =
    OffsetDateTime.parse(timestamp).atZoneSameInstant(seoul).format(displayTime)

@Composable
internal fun TransactionDetails(item: MoneyTx, state: UiState, vm: MoneybookViewModel, close: () -> Unit,
                                settle: (MoneyTx) -> Unit,
                                edit: (TransactionDetail) -> Unit) {
    val id = item.id
    var detail by remember(id) { mutableStateOf<TransactionDetail?>(null) }
    var cached by remember(id) { mutableStateOf(false) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var attempt by remember(id) { mutableIntStateOf(0) }
    var confirmDelete by remember(id) { mutableStateOf(false) }
    val change = state.changes.firstOrNull { it.original.id == id }
    fun showCached() {
        detail = TransactionDetail(item,
            state.payments.find { it.id == item.paymentMethodId }?.name,
            state.payments.find { it.id == item.destinationPaymentMethodId }?.name,
            null, state.categories.find { it.id == item.categoryId }?.name, emptyList())
        cached = true
    }
    LaunchedEffect(id, attempt, state.offline, state.needsLogin) {
        error = null
        if (state.offline || state.needsLogin) {
            showCached()
            return@LaunchedEffect
        }
        try {
            detail = vm.transactionDetail(id)
            cached = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            showCached()
        } catch (failure: HttpException) {
            if (failure.code() >= 500) showCached()
            else {
                detail = null
                error = "거래 상세를 불러오지 못했습니다."
            }
        } catch (_: Exception) {
            error = "거래 상세를 불러오지 못했습니다."
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("거래 삭제") },
            text = { Text("이 거래를 삭제할까요? 동기화되면 잔액에 반영됩니다.") },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("취소") } },
            confirmButton = {
                Button({
                    try {
                        vm.deleteTransaction(checkNotNull(detail).transaction)
                        close()
                    } catch (_: IOException) {
                        confirmDelete = false
                        error = "기기에 삭제를 저장하지 못했습니다."
                    } catch (_: IllegalStateException) {
                        confirmDelete = false
                        error = "이미 동기화 대기 중인 거래입니다."
                    }
                }, enabled = detail != null && change == null) { Text("삭제 예약") }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("거래 상세") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val data = detail
                when {
                    error != null -> {
                        Text(checkNotNull(error))
                        TextButton(onClick = { attempt++ }) { Text("다시 시도") }
                    }
                    data == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> {
                        val transaction = data.transaction
                        val type = when (transaction.type) {
                            "INCOME" -> "수입"
                            "TRANSFER" -> "이체"
                            else -> "지출"
                        }
                        Text(transaction.merchant ?: type, style = MaterialTheme.typography.titleLarge)
                        Text("$type ${won(transaction.amount)}")
                        Text(localTime(transaction.occurredAt))
                        if (transaction.type == "TRANSFER") {
                            data.paymentName?.let { Text("출금 수단 · $it") }
                            data.destinationPaymentName?.let { Text("입금 수단 · $it") }
                            Text("이체 수수료 · ${won(transaction.feeAmount)}")
                        } else {
                            data.paymentName?.let { Text("결제수단 · $it") }
                            data.debitAccountName?.let { Text("잔액 반영 계좌 · $it") }
                        }
                        data.categoryName?.let { Text("카테고리 · $it") }
                        transaction.memo?.takeIf(String::isNotBlank)?.let { Text("메모 · $it") }
                        if (data.hasSettlement) Text("정산이 연결된 지출입니다. 정산 화면에서 분담을 확인하세요.")
                        else if (state.ledger?.shared == true && state.canWrite && !cached && transaction.type == "EXPENSE") {
                            OutlinedButton({ settle(transaction) }, enabled = change == null) { Text("정산 만들기") }
                        }
                        HorizontalDivider()
                        if (cached) Text("기기에 저장된 거래입니다. 연결 자료는 온라인에서 확인할 수 있습니다.")
                        else {
                            Text("연결된 자료 ${data.receipts.size}건", style = MaterialTheme.typography.titleMedium)
                            if (data.receipts.isEmpty()) Text("연결된 자료가 없습니다.")
                        }
                        data.receipts.forEach { receipt ->
                            OutlinedCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(receipt.merchant ?: "가맹점 미입력", style = MaterialTheme.typography.titleSmall)
                                    Text(when (receipt.source) { "CARD_ALERT" -> "카드 승인 알림"; "CSV_IMPORT" -> "CSV 명세서"; else -> "영수증" })
                                    Text("결제금액 · ${won(receipt.amount)}")
                                    Text("결제 일시 · ${localTime(receipt.occurredAt)}")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { if (state.canWrite) detail?.let { data ->
            Button(onClick = { edit(data) }, enabled = change == null) { Text("수정") }
        } },
        dismissButton = {
            Row {
                TextButton(onClick = close) { Text("닫기") }
                if (state.canWrite && detail != null && detail?.hasSettlement != true) {
                    TextButton({ confirmDelete = true }, enabled = change == null) { Text("삭제") }
                }
            }
        }
    )
}
