package com.example.moneybook

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

data class BudgetStatus(val categoryId: Long?, val name: String, val amount: Long, val used: Long, val warningPercent: Int)
data class BudgetRequest(val categoryId: Long?, val amount: Long, val warningPercent: Int)
data class CategorySpending(val name: String, val amount: Long)
data class MonthlySpending(val month: String, val amount: Long)
data class SpendingReport(val total: Long, val previous: Long, val categories: List<CategorySpending>,
                          val trend: List<MonthlySpending>, val weekdays: List<Long>, val hours: List<Long>)
data class RecurringRule(val id: Long, val type: String, val amount: Long, val title: String, val cadence: String,
                         val intervalDays: Int, val nextDate: String, val end: String?, val mode: String, val active: Boolean,
                         val categoryId: Long, val paymentId: Long, val anchor: String)
data class RecurringRequest(val type: String, val amount: Long, val categoryId: Long, val paymentId: Long,
                            val title: String, val cadence: String, val intervalDays: Int,
                            val start: String, val end: String?, val mode: String)

private val planningZone = ZoneId.of("Asia/Seoul")
private val cadenceNames = mapOf("WEEKLY" to "매주", "MONTHLY" to "매월", "YEARLY" to "매년", "CUSTOM" to "일 간격")
private val modeNames = mapOf("AUTO" to "자동 등록", "CONFIRM" to "앱에서 확인 후 등록")
private fun percent(value: Double) = String.format(Locale.KOREA, "%.1f%%", value)

@Composable
internal fun PlanningScreen(state: UiState, vm: MoneybookViewModel, close: () -> Unit) {
    BackHandler(onBack = close)
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var month by remember { mutableStateOf(YearMonth.now(planningZone)) }
    var months by remember { mutableIntStateOf(6) }
    var budgets by remember { mutableStateOf<List<BudgetStatus>>(emptyList()) }
    var report by remember { mutableStateOf<SpendingReport?>(null) }
    var rules by remember { mutableStateOf<List<RecurringRule>>(emptyList()) }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var acting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<BudgetStatus?>(null) }
    var editingRule by remember { mutableStateOf<RecurringRule?>(null) }
    var removing by remember { mutableStateOf<RecurringRule?>(null) }
    LaunchedEffect(tab, month, months, revision) {
        loading = true
        error = null
        try {
            when (tab) {
                0 -> budgets = vm.budgets(month.toString())
                1 -> report = vm.analytics(month.toString(), months)
                else -> rules = vm.recurring()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "데이터를 불러오지 못했습니다."
        } finally {
            loading = false
        }
    }
    fun action(work: suspend () -> Unit) {
        acting = true
        scope.launch {
            try {
                work()
                revision++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "변경을 저장하지 못했습니다. 연결 상태와 거래 설정을 확인하세요."
            } finally {
                acting = false
            }
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(close) { Text("뒤로") }
            Text("가계부 계획", style = MaterialTheme.typography.headlineSmall)
            PlanningNotificationPermission()
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("예산", "지출 통계", "반복 거래").forEachIndexed { index, name ->
                FilterChip(tab == index, { tab = index }, { Text(name) }, enabled = !acting)
            }
        }
        if (tab != 2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton({ month = month.minusMonths(1) }) { Text("이전 달") }
                Text("${month.year}년 ${month.monthValue}월", style = MaterialTheme.typography.titleMedium)
                TextButton({ month = month.plusMonths(1) }) { Text("다음 달") }
            }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton({ revision++ }) { Text("다시 불러오기") }
            }
            if (loading || acting) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!loading) when (tab) {
                0 -> {
                    if (state.canWrite) Button({ editing = null; adding = true }) { Text("예산 설정") }
                    if (budgets.isEmpty()) Text("설정된 예산이 없습니다.")
                    budgets.forEach { budget ->
                        val ratio = budget.used.toDouble() / budget.amount
                        val status = when {
                            ratio >= 1 -> "초과"
                            ratio * 100 >= budget.warningPercent -> "경고"
                            ratio >= .5 -> "주의"
                            else -> "안정"
                        }
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(budget.name, style = MaterialTheme.typography.titleMedium)
                                Text("사용액 ${won(budget.used)} / ${won(budget.amount)}")
                                LinearProgressIndicator(progress = { ratio.coerceIn(0.0, 1.0).toFloat() }, Modifier.fillMaxWidth())
                                Text("${percent(ratio * 100)} · $status · 경고 기준 ${budget.warningPercent}%")
                                if (state.canWrite) TextButton({ editing = budget; adding = true }) { Text("예산 수정") }
                            }
                        }
                    }
                }
                1 -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(months == 6, { months = 6 }, { Text("6개월") })
                        FilterChip(months == 12, { months = 12 }, { Text("12개월") })
                    }
                    report?.let { SpendingDetails(it) }
                }
                else -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.canWrite) Button({ editingRule = null; adding = true }) { Text("반복 거래 추가") }
                        TextButton({ revision++ }) { Text("새로고침") }
                    }
                    if (rules.isEmpty()) Text("등록한 반복 거래가 없습니다.")
                    rules.forEach { rule ->
                        val completed = rule.end != null && rule.nextDate > rule.end
                        val due = rule.active && rule.nextDate <= LocalDate.now(planningZone).toString()
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(rule.title, style = MaterialTheme.typography.titleMedium)
                                val cadence = if (rule.cadence == "CUSTOM") "${rule.intervalDays}일마다" else cadenceNames[rule.cadence]
                                Text("${if (rule.type == "INCOME") "수입" else "지출"} ${won(rule.amount)} · $cadence")
                                Text(if (completed) "종료" else "다음 실행일 ${rule.nextDate}")
                                Text(modeNames[rule.mode].orEmpty() + if (due && rule.mode == "CONFIRM") " · 확인 대기" else "")
                                if (state.canWrite) Row {
                                    if (due && rule.mode == "CONFIRM") {
                                        Button({ action { vm.confirmRecurring(rule) } }, enabled = !acting) { Text("이번 거래 등록") }
                                    }
                                    if (!completed) TextButton({ action { vm.recurringState(rule, !rule.active) } }, enabled = !acting) {
                                        Text(if (rule.active) "일시정지" else "재개")
                                    }
                                }
                                if (state.canWrite) Row {
                                    TextButton({ editingRule = rule; adding = true }, enabled = !acting) { Text("편집") }
                                    TextButton({ removing = rule }, enabled = !acting) { Text("삭제") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (adding && tab == 0) BudgetForm(state, editing, { adding = false }) {
        vm.saveBudget(month.toString(), it)
        revision++
    }
    if (adding && tab == 2) RecurringForm(state, editingRule, { adding = false }) {
        val rule = editingRule
        if (rule == null) vm.addRecurring(it) else vm.editRecurring(rule.id, it)
        revision++
    }
    removing?.let { rule ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text("반복 규칙 삭제") },
            text = { Text("${rule.title}의 이후 반복을 중단합니다. 이미 등록된 거래는 유지됩니다.") },
            confirmButton = {
                TextButton({
                    removing = null
                    action { vm.deleteRecurring(rule.id) }
                }) { Text("규칙 삭제") }
            }, dismissButton = { TextButton({ removing = null }) { Text("취소") } })
    }
}

@Composable
private fun SpendingDetails(report: SpendingReport) {
    Text("월 지출 ${won(report.total)}", style = MaterialTheme.typography.headlineSmall)
    val change = report.total - report.previous
    val comparison = if (report.previous == 0L) "증감률 없음" else percent(change.toDouble() / report.previous * 100)
    Text("전월 ${won(report.previous)} · 차이 ${won(change)} · $comparison")
    Text("카테고리별 지출", style = MaterialTheme.typography.titleMedium)
    if (report.categories.isEmpty()) Text("집계할 지출이 없습니다.")
    report.categories.forEach {
        val fraction = it.amount.toDouble() / report.total
        SpendingBar(it.name, "${won(it.amount)} · ${percent(fraction * 100)}", fraction)
    }
    Text("월별 지출 추이", style = MaterialTheme.typography.titleMedium)
    val max = report.trend.maxOfOrNull { it.amount }?.coerceAtLeast(1) ?: 1
    report.trend.forEach { SpendingBar(it.month, won(it.amount), it.amount.toDouble() / max) }
    var patterns by remember { mutableStateOf(false) }
    TextButton({ patterns = !patterns }) { Text(if (patterns) "평균 지출 접기" else "요일·시간대 평균 보기") }
    if (patterns) {
        val weekdays = listOf("월", "화", "수", "목", "금", "토", "일")
        Text("요일별 평균", style = MaterialTheme.typography.titleMedium)
        report.weekdays.forEachIndexed { i, amount -> Text("${weekdays[i]}요일 · ${won(amount)}") }
        Text("시간대별 일평균", style = MaterialTheme.typography.titleMedium)
        report.hours.forEachIndexed { i, amount -> Text("${i}시 · ${won(amount)}") }
    }
}

@Composable
private fun SpendingBar(label: String, value: String, fraction: Double) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value)
        }
        LinearProgressIndicator(progress = { fraction.coerceIn(0.0, 1.0).toFloat() }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun BudgetForm(state: UiState, existing: BudgetStatus?, close: () -> Unit, save: suspend (BudgetRequest) -> Unit) {
    var selected by remember { mutableStateOf(existing?.categoryId?.toString().orEmpty()) }
    var amount by remember { mutableStateOf(existing?.amount?.toString().orEmpty()) }
    var warning by remember { mutableStateOf((existing?.warningPercent ?: 80).toString()) }
    val options = mapOf("" to "월 전체") + state.categories.filter { it.type == "EXPENSE" }.associate { it.id.toString() to it.name }
    val value = amount.toLongOrNull()?.takeIf { it > 0 }
    val threshold = warning.toIntOrNull()?.takeIf { it in 51..99 }
    SettingsEditor("예산 설정", value != null && threshold != null, close, save = {
        save(BudgetRequest(selected.toLongOrNull(), checkNotNull(value), checkNotNull(threshold)))
    }) { enabled ->
        if (existing == null && enabled) ReceiptChoice("예산 범위", selected, options) { selected = it }
        else Text(existing?.name ?: options[selected].orEmpty())
        OutlinedTextField(amount, { amount = it.filter { c -> c in '0'..'9' } },
            label = { Text("예산 금액 (원)") }, singleLine = true, enabled = enabled)
        OutlinedTextField(warning, { warning = it.filter { c -> c in '0'..'9' }.take(2) },
            label = { Text("경고 기준 (51~99%)") }, singleLine = true, enabled = enabled)
    }
}

@Composable
private fun RecurringForm(state: UiState, existing: RecurringRule?, close: () -> Unit, save: suspend (RecurringRequest) -> Unit) {
    var title by remember { mutableStateOf(existing?.title.orEmpty()) }
    var amount by remember { mutableStateOf(existing?.amount?.toString().orEmpty()) }
    var type by remember { mutableStateOf(existing?.type ?: "EXPENSE") }
    var category by remember { mutableStateOf(existing?.categoryId?.toString()) }
    var payment by remember { mutableStateOf(existing?.paymentId?.toString()) }
    var cadence by remember { mutableStateOf(existing?.cadence ?: "MONTHLY") }
    var interval by remember { mutableStateOf(existing?.intervalDays?.toString() ?: "7") }
    var mode by remember { mutableStateOf(existing?.mode ?: "CONFIRM") }
    var start by remember { mutableStateOf(existing?.anchor ?: LocalDate.now(planningZone).toString()) }
    var end by remember { mutableStateOf(existing?.end.orEmpty()) }
    val categories = state.categories.filter { it.type == type }.associate { it.id.toString() to it.name }
    val payments = state.payments.filter { it.type != "DEBIT_CARD" || it.linkedAccountId != null }
        .associate { it.id.toString() to it.name }
    val value = amount.toLongOrNull()?.takeIf { it > 0 }
    val days = if (cadence == "CUSTOM") interval.toIntOrNull()?.takeIf { it in 1..366 } else 1
    val first = runCatching { LocalDate.parse(start) }.getOrNull()
    val last = runCatching { LocalDate.parse(end) }.getOrNull()
    val valid = title.isNotBlank() && value != null && days != null && category in categories && payment in payments &&
        first != null && (end.isBlank() || last != null && last >= first)
    SettingsEditor(if (existing == null) "반복 거래 등록" else "반복 규칙 편집", valid, close, save = {
        save(RecurringRequest(type, checkNotNull(value), checkNotNull(category).toLong(), checkNotNull(payment).toLong(),
            title.trim(), cadence, checkNotNull(days), checkNotNull(first).toString(), last?.toString(), mode))
    }) { enabled ->
        OutlinedTextField(title, { title = it.take(100) }, label = { Text("거래 이름") }, singleLine = true, enabled = enabled)
        OutlinedTextField(amount, { amount = it.filter { c -> c in '0'..'9' } },
            label = { Text("금액 (원)") }, singleLine = true, enabled = enabled)
        if (enabled) {
            ReceiptChoice("유형", type, mapOf("EXPENSE" to "지출", "INCOME" to "수입")) { type = it; category = null }
            ReceiptChoice("카테고리 선택", category, categories) { category = it }
            ReceiptChoice("결제수단 선택", payment, payments) { payment = it }
            ReceiptChoice("반복 주기", cadence, cadenceNames) { cadence = it }
            ReceiptChoice("등록 방식", mode, modeNames) { mode = it }
        }
        if (cadence == "CUSTOM") OutlinedTextField(interval, { interval = it.take(3) },
            label = { Text("간격 (1~366일)") }, singleLine = true, enabled = enabled)
        OutlinedTextField(start, { start = it.take(10) }, label = { Text("시작일 (YYYY-MM-DD)") },
            singleLine = true, enabled = enabled && (existing == null || existing.nextDate == existing.anchor))
        OutlinedTextField(end, { end = it.take(10) }, label = { Text("종료일 (선택)") },
            singleLine = true, enabled = enabled)
    }
}
