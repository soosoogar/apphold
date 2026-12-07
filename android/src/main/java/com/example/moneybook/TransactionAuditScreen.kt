package com.example.moneybook

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class AuditReference(val id: Long, val name: String?) {
    fun display() = name ?: "#$id"
}
data class AuditSnapshot(
    val type: String, val amount: Long, val occurredAt: String, val merchant: String?, val memo: String?,
    val category: AuditReference?, val payment: AuditReference?, val destination: AuditReference?,
    val debitAccount: AuditReference?, val fee: Long, val source: String,
)
data class AuditAttachment(
    val id: Long, val source: String, val merchant: String?, val amount: Long, val occurredAt: String,
)
data class AuditEvent(
    val id: Long, val transactionId: Long, val actorId: Long?, val actorName: String, val operation: String,
    val recordedAt: String, val before: AuditSnapshot?, val after: AuditSnapshot?, val attachment: AuditAttachment?,
)
data class AuditPage(val items: List<AuditEvent>, val nextBefore: Long?)

private val auditTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
    .withZone(ZoneId.of("Asia/Seoul"))

@Composable
internal fun TransactionAuditScreen(ledger: LedgerChoice, vm: MoneybookViewModel, close: () -> Unit) {
    var entries by remember(ledger.id) { mutableStateOf(emptyList<AuditEvent>()) }
    var cursor by remember(ledger.id) { mutableStateOf<Long?>(null) }
    var requested by remember(ledger.id) { mutableStateOf<Long?>(null) }
    var revision by remember(ledger.id) { mutableIntStateOf(0) }
    var loading by remember(ledger.id) { mutableStateOf(true) }
    var error by remember(ledger.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(ledger.id, revision) {
        loading = true
        error = null
        try {
            val result = vm.transactionAudit(ledger.id, requested)
            entries = if (requested == null) result.items else entries + result.items
            cursor = result.nextBefore
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: HttpException) {
            if (failure.code() == 404 || failure.code() == 403) {
                entries = emptyList()
                cursor = null
                error = "공유 가계부 접근 권한을 확인하세요."
            } else error = "감사 로그를 불러오지 못했습니다."
        } catch (_: Exception) {
            error = "감사 로그를 불러오지 못했습니다."
        } finally {
            loading = false
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(close) { Text("뒤로") }
            Text("거래 감사 로그", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            TextButton({ requested = null; revision++ }, enabled = !loading) { Text("새로고침") }
        }
        Text(ledger.name, style = MaterialTheme.typography.titleMedium)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
        if (!loading && error == null && entries.isEmpty()) {
            Text("기록된 거래 변경이 없습니다.", modifier = Modifier.padding(top = 16.dp))
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            items(entries, key = { it.id }) { AuditCard(it) }
            cursor?.let { next ->
                item {
                    TextButton({ requested = next; revision++ }, enabled = !loading) { Text("이전 기록 더 보기") }
                }
            }
        }
    }
}

@Composable
private fun AuditCard(event: AuditEvent) {
    var expanded by rememberSaveable(event.id) { mutableStateOf(false) }
    val snapshot = event.after ?: event.before ?: return
    val action = when (event.operation) {
        "CREATE" -> "등록"
        "UPDATE" -> "수정"
        "DELETE" -> "삭제"
        else -> "자료 연결"
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("$action · ${snapshot.merchant ?: transactionType(snapshot.type)}",
                style = MaterialTheme.typography.titleMedium)
            Text("${event.actorName} · ${auditTime.format(OffsetDateTime.parse(event.recordedAt))}",
                style = MaterialTheme.typography.bodySmall)
            if (event.before != null && event.after != null) {
                val old = fields(event.before)
                fields(event.after).forEach { (label, value) ->
                    val previous = old[label]
                    if (previous != value) Text("$label · ${previous ?: "없음"} → ${value ?: "없음"}")
                }
            } else if (event.attachment != null) {
                Text("${auditSource(event.attachment.source)} · ${won(event.attachment.amount)}")
            } else {
                Text("${transactionType(snapshot.type)} ${won(snapshot.amount)}")
            }
            if (expanded) {
                val actor = event.actorId?.let { " · 계정 #$it" }.orEmpty()
                Text("거래 #${event.transactionId}$actor", style = MaterialTheme.typography.bodySmall)
                fields(snapshot).forEach { (label, value) -> value?.let { Text("$label · $it") } }
                event.attachment?.let { attachment ->
                    Text("연결 자료 #${attachment.id} · ${localTime(attachment.occurredAt)}")
                    attachment.merchant?.let { Text("자료 가맹점 · $it") }
                }
            }
            TextButton({ expanded = !expanded }, modifier = Modifier.align(Alignment.End)) {
                Text(if (expanded) "접기" else "세부 항목")
            }
        }
    }
}

private fun fields(snapshot: AuditSnapshot) = linkedMapOf(
    "유형" to transactionType(snapshot.type),
    "금액" to won(snapshot.amount),
    "거래 일시" to auditTime.format(OffsetDateTime.parse(snapshot.occurredAt)),
    "가맹점" to snapshot.merchant,
    "카테고리" to snapshot.category?.let { "${it.display()} (#${it.id})" },
    "결제수단" to snapshot.payment?.let { "${it.display()} (#${it.id})" },
    "입금 수단" to snapshot.destination?.let { "${it.display()} (#${it.id})" },
    "잔액 반영 계좌" to snapshot.debitAccount?.let { "${it.display()} (#${it.id})" },
    "수수료" to if (snapshot.type == "TRANSFER") won(snapshot.fee) else null,
    "메모" to snapshot.memo,
    "출처" to auditSource(snapshot.source),
)

private fun transactionType(type: String) = when (type) {
    "INCOME" -> "수입"
    "TRANSFER" -> "이체"
    else -> "지출"
}

private fun auditSource(source: String) = when (source) {
    "RECEIPT" -> "영수증"
    "CARD_ALERT" -> "카드 승인 알림"
    "CSV_IMPORT" -> "CSV 명세서"
    "RECURRING" -> "반복 거래"
    else -> "직접 입력"
}
