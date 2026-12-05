package com.example.moneybook

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun PaymentBalances(payments: List<PaymentMethod>, close: () -> Unit, add: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("결제수단별 잔액") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (payments.isEmpty()) Text("등록한 결제수단이 없습니다.")
                payments.forEach { method ->
                    val balanceLabel = if (method.type == "CREDIT_CARD") "사용액" else "잔액"
                    Text(method.name, style = MaterialTheme.typography.titleMedium)
                    Text("${paymentTypes[method.type] ?: method.type} · $balanceLabel ${won(method.balance)}")
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                }
            }
        },
        confirmButton = { Button(onClick = add) { Text("결제수단 추가") } },
        dismissButton = { TextButton(onClick = close) { Text("닫기") } }
    )
}

private val displayTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
private val seoul = ZoneId.of("Asia/Seoul")
internal fun localTime(timestamp: String): String =
    OffsetDateTime.parse(timestamp).atZoneSameInstant(seoul).format(displayTime)

@Composable
internal fun TransactionDetails(id: Long, vm: MoneybookViewModel, close: () -> Unit, edit: (TransactionDetail) -> Unit) {
    var detail by remember(id) { mutableStateOf<TransactionDetail?>(null) }
    var error by remember(id) { mutableStateOf(false) }
    var attempt by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(id, attempt) {
        error = false
        try {
            detail = vm.transactionDetail(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        }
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
                    error -> {
                        Text("거래 상세를 불러오지 못했습니다.")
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
                        }
                        data.categoryName?.let { Text("카테고리 · $it") }
                        transaction.memo?.takeIf(String::isNotBlank)?.let { Text("메모 · $it") }
                        HorizontalDivider()
                        Text("연결된 영수증 ${data.receipts.size}건", style = MaterialTheme.typography.titleMedium)
                        if (data.receipts.isEmpty()) Text("연결된 영수증이 없습니다.")
                        data.receipts.forEach { receipt ->
                            OutlinedCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(receipt.merchant ?: "가맹점 미입력", style = MaterialTheme.typography.titleSmall)
                                    Text("결제금액 · ${won(receipt.amount)}")
                                    Text("결제 일시 · ${localTime(receipt.occurredAt)}")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { detail?.let { data -> Button(onClick = { edit(data) }) { Text("수정") } } },
        dismissButton = { TextButton(onClick = close) { Text("닫기") } }
    )
}
