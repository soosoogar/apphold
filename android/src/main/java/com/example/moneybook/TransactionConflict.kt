package com.example.moneybook

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun TransactionConflict(
    change: TransactionChange, state: UiState, close: () -> Unit, resolve: (Boolean) -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (change.conflict) "거래 동기화 충돌" else "거래 동기화 실패") },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                change.failure?.let { Text(it) }
                if (change.conflict) {
                    Text("서버 거래", style = MaterialTheme.typography.titleSmall)
                    val server = change.server
                    Text(if (server == null) "삭제된 거래" else describe(server, state))
                }
                Text("기기 변경", style = MaterialTheme.typography.titleSmall)
                Text(if (change.deleting) "거래 삭제\n${describe(change.original, state)}" else describe(change.preview(), state))
            }
        },
        confirmButton = {
            if (change.conflict && change.server != null) {
                Button({ resolve(true) }) { Text(if (change.deleting) "서버 거래 삭제" else "기기 변경 적용") }
            } else Button({ resolve(false) }) { Text("기기 변경 취소") }
        },
        dismissButton = {
            if (change.conflict && change.server != null) TextButton({ resolve(false) }) { Text("서버 내용 유지") }
            else TextButton(close) { Text("닫기") }
        },
    )
}

private fun describe(item: MoneyTx, state: UiState): String = buildString {
    val type = when (item.type) {
        "INCOME" -> "수입"
        "TRANSFER" -> "이체"
        else -> "지출"
    }
    appendLine(listOfNotNull(item.merchant, "$type ${won(item.amount)}").joinToString(" · "))
    append(localTime(item.occurredAt))
    state.payments.find { it.id == item.paymentMethodId }?.name?.let { append("\n$it") }
    if (item.type == "TRANSFER") {
        state.payments.find { it.id == item.destinationPaymentMethodId }?.name?.let { append(" → $it") }
        append("\n수수료 ${won(item.feeAmount)}")
    }
    state.categories.find { it.id == item.categoryId }?.name?.let { append(" · $it") }
    item.memo?.let { append("\n메모 · $it") }
}
