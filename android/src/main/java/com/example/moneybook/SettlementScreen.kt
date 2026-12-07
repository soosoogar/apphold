package com.example.moneybook

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.math.BigInteger

data class SettlementPart(val memberId: Long, val value: Long)
data class SettlementCreate(val transactionId: Long, val payerId: Long, val mode: String, val parts: List<SettlementPart>)
data class SettlementShare(
    val memberId: Long, val memberName: String, val amount: Long, val sentAt: String?, val receivedAt: String?,
)
data class SettlementPlan(
    val id: Long, val transactionId: Long, val payerId: Long, val payerName: String, val title: String,
    val amount: Long, val mode: String, val createdAt: String, val shares: List<SettlementShare>,
) {
    val outgoing get() = shares.filter { it.memberId != payerId && it.amount > 0 }
    val completed get() = outgoing.all { it.receivedAt != null }
}

private val modes = mapOf("EQUAL" to "균등", "FIXED" to "직접 입력", "RATIO" to "비율")

@Composable
internal fun SettlementScreen(state: UiState, vm: MoneybookViewModel, close: () -> Unit) {
    val ledger = checkNotNull(state.ledger)
    val account = checkNotNull(state.auth).memberId
    val scope = rememberCoroutineScope()
    var plans by remember(ledger.id) { mutableStateOf(emptyList<SettlementPlan>()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var cancelling by remember { mutableStateOf<SettlementPlan?>(null) }
    LaunchedEffect(ledger.id, revision) {
        loading = true
        error = null
        try {
            plans = vm.settlements(ledger.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure is HttpException && failure.code() in listOf(403, 404)) plans = emptyList()
            error = "정산을 불러오지 못했습니다."
        } finally {
            loading = false
        }
    }
    fun act(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                work()
                plans = vm.settlements(ledger.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "정산을 반영하지 못했습니다. 새로고침 후 상태를 확인하세요."
            } finally {
                busy = false
            }
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(close) { Text("뒤로") }
            Text("공유 정산", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            TextButton({ revision++ }, enabled = !loading && !busy) { Text("새로고침") }
        }
        Text(ledger.name, style = MaterialTheme.typography.titleMedium)
        if (loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!loading && plans.isEmpty() && error == null) Text("공유 지출의 거래 상세에서 정산을 만들 수 있습니다.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            items(plans, key = { it.id }) { plan ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(plan.title, style = MaterialTheme.typography.titleLarge)
                        Text("${won(plan.amount)} · ${modes[plan.mode]} · ${if (plan.completed) "정산 완료" else "정산 진행 중"}")
                        Text("결제자 · ${plan.payerName}")
                        Text(plan.shares.joinToString(" · ") { "${it.memberName} ${won(it.amount)}" },
                            style = MaterialTheme.typography.bodySmall)
                        plan.outgoing.forEach { share ->
                            HorizontalDivider()
                            Text("${share.memberName} → ${plan.payerName} · ${won(share.amount)}",
                                style = MaterialTheme.typography.titleMedium)
                            val status = when {
                                share.receivedAt != null -> "수령 완료 · ${localTime(share.receivedAt)}"
                                share.sentAt != null -> "송금 완료 · 수령 확인 대기"
                                else -> "송금 대기"
                            }
                            Text(status)
                            if (state.canWrite && share.receivedAt == null) {
                                val step = when {
                                    share.sentAt == null && share.memberId == account -> "SENT"
                                    share.sentAt != null && plan.payerId == account -> "RECEIVED"
                                    else -> null
                                }
                                step?.let {
                                    Button({ act { vm.updateSettlement(ledger.id, plan.id, share.memberId, step) } },
                                        enabled = !busy && !loading && !state.offline && !state.needsLogin) {
                                        Text(if (step == "SENT") "송금 완료 표시" else "수령 완료 표시")
                                    }
                                }
                            }
                        }
                        if (state.canWrite && plan.shares.none { it.sentAt != null }) {
                            TextButton({ cancelling = plan }, enabled = !busy && !loading && !state.offline && !state.needsLogin) {
                                Text("정산 취소")
                            }
                        }
                    }
                }
            }
        }
    }
    cancelling?.let { plan ->
        AlertDialog(
            onDismissRequest = { cancelling = null },
            title = { Text("정산 취소") },
            text = { Text("${plan.title}의 분담과 송금 요청을 취소할까요? 원래 지출은 유지됩니다.") },
            confirmButton = { Button({ cancelling = null; act { vm.cancelSettlement(ledger.id, plan.id) } }) { Text("정산 취소") } },
            dismissButton = { TextButton({ cancelling = null }) { Text("닫기") } },
        )
    }
}

@Composable
internal fun SettlementForm(transaction: MoneyTx, state: UiState, vm: MoneybookViewModel, close: () -> Unit, saved: () -> Unit) {
    val ledger = checkNotNull(state.ledger)
    val account = checkNotNull(state.auth).memberId
    val scope = rememberCoroutineScope()
    var members by remember { mutableStateOf(emptyList<LedgerParticipant>()) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var payer by remember { mutableStateOf(account) }
    var mode by remember { mutableStateOf("EQUAL") }
    val inputs = remember { mutableStateMapOf<Long, String>() }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ledger.id) {
        try {
            members = vm.participants(ledger.id).filter { it.role != "VIEWER" }
            selected = members.map { it.id }.take(100).toSet() + payer
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "정산 참여자를 불러오지 못했습니다."
        } finally {
            loading = false
        }
    }
    val parts = members.filter { it.id in selected }.map { member ->
        SettlementPart(member.id, when (mode) {
            "FIXED" -> inputs[member.id]?.toLongOrNull() ?: -1
            "RATIO" -> (inputs[member.id] ?: "1").toLongOrNull() ?: -1
            else -> 1L
        })
    }
    val valid = parts.size in 2..100 && parts.any { it.memberId == payer } && when (mode) {
        "RATIO" -> parts.all { it.value > 0 }
        "FIXED" -> parts.all { it.value >= 0 } &&
            parts.fold(BigInteger.ZERO) { sum, part -> sum + BigInteger.valueOf(part.value) } == BigInteger.valueOf(transaction.amount)
        else -> true
    }
    AlertDialog(
        onDismissRequest = { if (!saving) close() },
        title = { Text("공유 지출 나누기") },
        text = {
            Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${transaction.merchant ?: "공유 지출"} · ${won(transaction.amount)}")
                if (loading || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (!loading && members.size < 2) Text("소유자·편집자 중 두 명 이상이 필요합니다.")
                if (members.isNotEmpty() && !saving) {
                    Text("결제자")
                    ReceiptChoice("결제자 선택", payer.toString(), members.associate { it.id.toString() to it.nickname }) {
                        payer = it.toLong()
                        selected = selected + payer
                    }
                    Text("분담 방식")
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        modes.forEach { (key, label) ->
                            FilterChip(mode == key, { mode = key; inputs.clear() }, { Text(label) })
                        }
                    }
                    Text("참여자")
                    members.forEach { member ->
                        FilterChip(member.id in selected, {
                            selected = if (member.id in selected) selected - member.id else selected + member.id
                        }, { Text(member.nickname) }, enabled = member.id != payer)
                        if (member.id in selected && mode != "EQUAL") {
                            OutlinedTextField(inputs[member.id] ?: if (mode == "RATIO") "1" else "",
                                { inputs[member.id] = it.filter { digit -> digit in '0'..'9' }.take(19) },
                                label = { Text(if (mode == "FIXED") "${member.nickname} 분담액 (원)" else "${member.nickname} 비율") },
                                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        }
                    }
                    if (mode == "FIXED") Text("분담액 합계가 ${won(transaction.amount)}이어야 합니다.")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button({
                saving = true
                error = null
                scope.launch {
                    try {
                        vm.createSettlement(ledger.id, SettlementCreate(transaction.id, payer, mode, parts))
                        saved()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: HttpException) {
                        error = if (failure.code() == 409) "이미 정산이 있습니다. 정산 화면에서 확인하세요."
                            else "정산을 저장하지 못했습니다. 참여자와 분담액을 확인하세요."
                    } catch (_: Exception) {
                        error = "정산을 저장하지 못했습니다."
                    } finally {
                        saving = false
                    }
                }
            }, enabled = valid && !loading && !saving && state.canWrite) { Text("정산 저장") }
        },
        dismissButton = { TextButton(close, enabled = !saving) { Text("닫기") } },
    )
}
