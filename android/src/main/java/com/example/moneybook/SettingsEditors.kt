package com.example.moneybook

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CategoryList(categories: List<Category>, canWrite: Boolean, close: () -> Unit, add: () -> Unit, edit: (Category) -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("카테고리 관리") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (categories.isEmpty()) Text("등록한 카테고리가 없습니다.")
                categories.forEach { category ->
                    ListItem(
                        headlineContent = { Text(category.name) },
                        supportingContent = { Text(if (category.type == "INCOME") "수입" else "지출") },
                        trailingContent = { if (canWrite) TextButton({ edit(category) }) { Text("${category.name} 편집") } }
                    )
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { if (canWrite) Button(add) { Text("카테고리 추가") } },
        dismissButton = { TextButton(close) { Text("닫기") } }
    )
}

@Composable
internal fun CategoryEditor(category: Category?, vm: MoneybookViewModel, close: () -> Unit) {
    var name by remember(category?.id) { mutableStateOf(category?.name.orEmpty()) }
    var type by remember(category?.id) { mutableStateOf(category?.type ?: "EXPENSE") }
    SettingsEditor(if (category == null) "카테고리 추가" else "카테고리 편집", name.isNotBlank(), close,
        save = { vm.saveCategory(category, type, name.trim()) }) { enabled ->
        if (category == null) {
            ReceiptChoice("유형", type, mapOf("EXPENSE" to "지출", "INCOME" to "수입")) { type = it }
        } else {
            Text(if (type == "INCOME") "유형 · 수입" else "유형 · 지출")
        }
        OutlinedTextField(name, { name = it.take(50) }, label = { Text("카테고리 이름") },
            singleLine = true, enabled = enabled)
    }
}

@Composable
internal fun PaymentEditor(payments: List<PaymentMethod>, payment: PaymentMethod?, vm: MoneybookViewModel, close: () -> Unit) {
    var name by remember(payment?.id) { mutableStateOf(payment?.name.orEmpty()) }
    var type by remember(payment?.id) { mutableStateOf(payment?.type ?: "ACCOUNT") }
    var balance by remember { mutableStateOf("") }
    var linked by remember(payment?.id) { mutableStateOf(payment?.linkedAccountId?.toString()) }
    val accounts = payments.filter { it.type == "ACCOUNT" }.associate { it.id.toString() to it.name }
    val debit = type == "DEBIT_CARD"
    val initial = if (balance.isBlank()) 0L else balance.toLongOrNull()
    val valid = name.isNotBlank() && (!debit || linked in accounts) && (payment != null || debit || initial != null)

    SettingsEditor(if (payment == null) "결제수단 추가" else "결제수단 편집", valid, close,
        save = {
            vm.savePayment(payment, PaymentCreate(type, name.trim(), if (debit) 0 else initial ?: 0,
                if (debit) linked?.toLongOrNull() else null))
        }) { enabled ->
        if (payment == null && enabled) {
            ReceiptChoice("종류", type, paymentTypes) { type = it }
        } else {
            Text(paymentTypes[type] ?: type)
        }
        OutlinedTextField(name, { name = it.take(60) }, label = { Text("결제수단 이름") },
            singleLine = true, enabled = enabled)
        if (debit) {
            Text("연결 계좌")
            if (enabled) ReceiptChoice("계좌 선택", linked, accounts) { linked = it }
            if (accounts.isEmpty()) Text("연결할 계좌를 먼저 등록하세요.")
        } else if (payment == null) {
            OutlinedTextField(balance, { balance = it.filter { ch -> ch in '0'..'9' } },
                label = { Text("시작 잔액 (원)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, enabled = enabled)
        }
    }
}

@Composable
internal fun SettingsEditor(title: String, valid: Boolean, close: () -> Unit, save: suspend () -> Unit,
                           fields: @Composable (Boolean) -> Unit) {
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!saving) close() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fields(!saving)
                if (error) Text("저장하지 못했습니다. 입력값과 연결 상태를 확인하세요.", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(close, enabled = !saving) { Text("취소") } },
        confirmButton = {
            Button(enabled = valid && !saving, onClick = {
                saving = true
                error = false
                scope.launch {
                    try {
                        save()
                        close()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        error = true
                    } finally {
                        saving = false
                    }
                }
            }) { Text("저장") }
        }
    )
}
