package com.example.moneybook

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

internal data class BrowseFilters(
    val from: String? = null, val to: String? = null, val keyword: String? = null,
    val type: String? = null, val categoryId: Long? = null, val paymentId: Long? = null,
    val order: String = "NEWEST"
)

private val browseZone = ZoneId.of("Asia/Seoul")
private val types = mapOf("" to "전체 유형", "INCOME" to "수입", "EXPENSE" to "지출", "TRANSFER" to "이체")
private val orders = mapOf("NEWEST" to "최신순", "OLDEST" to "오래된순", "AMOUNT_HIGH" to "금액 높은순", "AMOUNT_LOW" to "금액 낮은순")
private val incomeColor = Color(0xFF216449)
private val expenseColor = Color(0xFFAD3939)

@Composable
internal fun TransactionBrowse(state: UiState, vm: MoneybookViewModel, calendar: Boolean,
                               close: () -> Unit, open: (MoneyTx) -> Unit) {
    BackHandler(onBack = close)
    var month by remember { mutableStateOf(YearMonth.now(browseZone)) }
    var day by remember { mutableStateOf(LocalDate.now(browseZone)) }
    var daily by remember { mutableStateOf<List<DailyTotals>?>(null) }
    var calendarError by remember { mutableStateOf(false) }
    var calendarRetry by remember { mutableIntStateOf(0) }
    var keyword by remember { mutableStateOf("") }
    var filters by remember { mutableStateOf(BrowseFilters()) }
    var filtering by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val cardRevision by CardInbox.saved.collectAsState()
    val applied = if (calendar) BrowseFilters(from = day.toString(), to = day.toString()) else filters

    LaunchedEffect(calendar, month, calendarRetry, cardRevision) {
        if (calendar) {
            daily = null
            calendarError = false
            try {
                daily = vm.calendar(month.toString())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                calendarError = true
            }
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(close) { Text("뒤로") }
            Text(if (calendar) "거래 캘린더" else "거래 검색", style = MaterialTheme.typography.headlineSmall)
        }
        if (!calendar) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    keyword, { keyword = it.take(100) }, Modifier.weight(1f),
                    label = { Text("가맹점·메모 검색") }, singleLine = true
                )
                Button({ filters = filters.copy(keyword = keyword.trim().ifEmpty { null }); revision++ }) { Text("검색") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ filtering = true }) { Text("필터·정렬") }
                Text(orders.getValue(filters.order), style = MaterialTheme.typography.bodySmall)
                TextButton({
                    keyword = ""
                    filters = BrowseFilters()
                    revision++
                }) { Text("초기화") }
            }
            val labels = listOfNotNull(
                filters.type?.let { types[it] },
                filters.from?.let { "$it 이후" },
                filters.to?.let { "$it 이전" },
                filters.categoryId?.let { id -> state.categories.firstOrNull { it.id == id }?.name },
                filters.paymentId?.let { id -> state.payments.firstOrNull { it.id == id }?.name }
            )
            if (labels.isNotEmpty()) {
                Text(labels.joinToString(" · "), Modifier.padding(bottom = 8.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
        }

        key(applied, revision, cardRevision) {
            BrowseResults(applied, vm, open, day = if (calendar) day else null) {
                if (calendar) {
                    CalendarGrid(month, day, daily.orEmpty(), { delta ->
                        month = month.plusMonths(delta)
                        day = month.atDay(1)
                    }, { day = it })
                    if (calendarError) TextButton({ calendarRetry++ }) { Text("캘린더 다시 불러오기") }
                    else if (daily == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val totals = daily?.firstOrNull { it.date == day.toString() }
                    Text("$day 내역", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium)
                    daily?.let {
                        Text("수입 ${won(totals?.income ?: 0)} · 지출 ${won(totals?.expense ?: 0)}" +
                            (totals?.transfers?.takeIf { count -> count > 0 }?.let { count -> " · 이체 ${count}건" } ?: ""))
                    }
                }
            }
        }
    }
    if (filtering) {
        BrowseFilterDialog(filters, state, { filtering = false }) {
            filters = it.copy(keyword = keyword.trim().ifEmpty { null })
            revision++
            filtering = false
        }
    }
}

@Composable
private fun CalendarGrid(month: YearMonth, day: LocalDate, totals: List<DailyTotals>,
                         move: (Long) -> Unit, select: (LocalDate) -> Unit) {
    val first = month.atDay(1)
    val blanks = first.dayOfWeek.value % 7
    val rows = (blanks + month.lengthOfMonth() + 6) / 7
    val lookup = totals.associateBy { it.date }
    val numbers = remember { NumberFormat.getIntegerInstance(Locale.KOREA) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton({ move(-1) }) { Text("이전 달") }
        Text("${month.year}년 ${month.monthValue}월", style = MaterialTheme.typography.titleMedium)
        TextButton({ move(1) }) { Text("다음 달") }
    }
    Row(Modifier.fillMaxWidth()) {
        listOf("일", "월", "화", "수", "목", "금", "토").forEach {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text(it, style = MaterialTheme.typography.labelSmall) }
        }
    }
    repeat(rows) { row ->
        Row(Modifier.fillMaxWidth()) {
            repeat(7) { column ->
                val number = row * 7 + column - blanks + 1
                if (number !in 1..month.lengthOfMonth()) {
                    Spacer(Modifier.weight(1f).height(56.dp))
                } else {
                    val date = month.atDay(number)
                    val total = lookup[date.toString()]
                    Surface(
                        modifier = Modifier.weight(1f).height(56.dp).padding(1.dp)
                            .semantics { contentDescription = date.toString() }
                            .clickable { select(date) },
                        color = if (date == day) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(number.toString(), style = MaterialTheme.typography.labelLarge)
                            if ((total?.income ?: 0) > 0) Text(
                                "+" + numbers.format(total?.income), color = incomeColor,
                                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            if ((total?.expense ?: 0) > 0) Text(
                                "−" + numbers.format(total?.expense), color = expenseColor,
                                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            if ((total?.transfers ?: 0) > 0 && (total?.income ?: 0) == 0L && (total?.expense ?: 0) == 0L) {
                                Text("이체", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseResults(filters: BrowseFilters, vm: MoneybookViewModel, open: (MoneyTx) -> Unit,
                          day: LocalDate?, header: @Composable () -> Unit) {
    var items by remember { mutableStateOf<List<MoneyTx>>(emptyList()) }
    var total by remember { mutableLongStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(page, attempt) {
        loading = true
        error = false
        try {
            val result = vm.browse(filters, page)
            items = if (page == 0) result.items else (items + result.items).distinctBy { it.id }
            total = result.total
            more = result.hasNext
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        } finally {
            loading = false
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item { header() }
        if (!loading && !error) item {
            Text(if (total == 0L) "조건에 맞는 거래가 없습니다." else "거래 ${total}건",
                Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
        items(items, key = { it.id }) { transaction ->
            val type = types[transaction.type] ?: "거래"
            val prefix = when (transaction.type) { "INCOME" -> "+"; "EXPENSE" -> "−"; else -> "" }
            ListItem(
                modifier = Modifier.clickable { open(transaction) },
                headlineContent = { Text(transaction.merchant ?: transaction.memo ?: type) },
                supportingContent = { Text(if (day == null) "${localTime(transaction.occurredAt)} · $type"
                    else "${localTime(transaction.occurredAt).takeLast(5)} · $type") },
                trailingContent = { Text(prefix + won(transaction.amount), color = when (transaction.type) {
                    "EXPENSE" -> expenseColor
                    "INCOME" -> incomeColor
                    else -> MaterialTheme.colorScheme.onSurface
                }) }
            )
            HorizontalDivider()
        }
        item {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (error) TextButton({ attempt++ }) { Text("거래 내역 다시 불러오기") }
            else if (more) OutlinedButton({ page++ }) { Text("더 보기") }
        }
    }
}

@Composable
private fun BrowseFilterDialog(filters: BrowseFilters, state: UiState, close: () -> Unit,
                               apply: (BrowseFilters) -> Unit) {
    var from by remember { mutableStateOf(filters.from.orEmpty()) }
    var to by remember { mutableStateOf(filters.to.orEmpty()) }
    var type by remember { mutableStateOf(filters.type.orEmpty()) }
    var category by remember { mutableStateOf(filters.categoryId?.toString().orEmpty()) }
    var payment by remember { mutableStateOf(filters.paymentId?.toString().orEmpty()) }
    var order by remember { mutableStateOf(filters.order) }
    val categoryOptions = mapOf("" to "전체 카테고리") + state.categories
        .filter { type.isEmpty() || it.type == type }.associate { it.id.toString() to it.name }
    val paymentOptions = mapOf("" to "전체 결제수단") + state.payments.associate { it.id.toString() to it.name }
    val start = runCatching { LocalDate.parse(from) }.getOrNull()
    val end = runCatching { LocalDate.parse(to) }.getOrNull()
    val datesValid = (from.isBlank() || start != null) && (to.isBlank() || end != null) &&
        (start == null || end == null || start <= end)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("거래 필터·정렬") },
        text = {
            Column(Modifier.heightIn(max = 510.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(from, { from = it.take(10) }, label = { Text("시작일 (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(to, { to = it.take(10) }, label = { Text("종료일 (YYYY-MM-DD)") }, singleLine = true)
                if (!datesValid) Text("날짜와 기간을 확인하세요.", color = MaterialTheme.colorScheme.error)
                ReceiptChoice("거래 유형", type, types) { type = it; category = "" }
                ReceiptChoice("카테고리", category, categoryOptions) { category = it }
                ReceiptChoice("결제수단", payment, paymentOptions) { payment = it }
                ReceiptChoice("정렬", order, orders) { order = it }
            }
        },
        dismissButton = { TextButton(close) { Text("취소") } },
        confirmButton = {
            Button(enabled = datesValid, onClick = {
                apply(filters.copy(from = start?.toString(), to = end?.toString(), type = type.ifEmpty { null },
                    categoryId = category.toLongOrNull(), paymentId = payment.toLongOrNull(), order = order))
            }) { Text("적용") }
        }
    )
}
