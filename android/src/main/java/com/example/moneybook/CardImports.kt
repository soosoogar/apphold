package com.example.moneybook

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.gson.Gson
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

internal data class ImportRow(val id: String, val source: String, val merchant: String, val date: String, val amount: Long)
internal data class CardAutoSaveRule(val ledger: Long, val payment: Long, val category: Long)
internal const val KB_PAY_PACKAGE = "com.kbcard.cxh.appcard"
internal data class CardFile(val rows: List<ImportRow>, val skipped: Int)
private val importZone = ZoneId.of("Asia/Seoul")
private val importFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
private val money = Regex("""(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)""")
private fun amount(text: String): Long? = text.trim().removeSuffix("원").trim().takeIf(money::matches)
    ?.replace(",", "")?.toLongOrNull()?.takeIf { it > 0 }
private fun key(value: String) = UUID.nameUUIDFromBytes(value.toByteArray(Charsets.UTF_8)).toString()

private val approvedAlert = Regex("""승인(?!\h*번호)""")
private val rejectedAlert = Regex("""취소|거절|해외|승인\s*실패|미승인|승인\s*예정""")
private val trailingAlertDetails = Regex("""\h*(?:누적(?:\h*(?:액|금액|이용금액))?|잔액|한도|결제예정)\h*[:：]?\h*(?=[0-9₩]|$).*""")
private val cardWon = Regex("""(?<![\d.,-])([0-9][0-9,]*)\s*원""")
private val alertDate = Regex("""(?<!\d)(?:(\d{4})[-./])?(\d{1,2})[-./](\d{1,2})\s+(\d{1,2}):(\d{2})(?!\d)""")
private val labelledMerchant = Regex("""(?m)^\h*(?:가맹점(?:명)?|이용\s*가맹점|이용처)(?:\h*[:：]\h*|\h+)([^\r\n]+)""")

internal fun parseCardNotification(identity: String, text: String, postedAt: Long): ImportRow? {
    if (!approvedAlert.containsMatchIn(text) || rejectedAlert.containsMatchIn(text)) return null
    val transaction = trailingAlertDetails.replace(text, "")
    val amounts = cardWon.findAll(transaction).toList()
    val amountMatch = amounts.firstOrNull() ?: return null
    val won = amounts.map { amount(it.groupValues[1]) }.distinct().singleOrNull() ?: return null
    val posted = Instant.ofEpochMilli(postedAt).atZone(importZone).toLocalDateTime()
    val time = alertDate.find(transaction)
    val occurredAt = if (time == null) posted else {
        val (year, month, day, hour, minute) = time.destructured
        runCatching {
            val explicitYear = year.toIntOrNull()
            val candidate = LocalDateTime.of(explicitYear ?: posted.year, month.toInt(), day.toInt(), hour.toInt(), minute.toInt())
            if (explicitYear == null && candidate.isAfter(posted.plusDays(1))) candidate.minusYears(1) else candidate
        }.getOrNull() ?: return null
    }
    val merchant = labelledMerchant.find(transaction)?.groupValues?.get(1)?.trim()
        ?: time?.takeIf { it.range.first > amountMatch.range.last }?.let {
            transaction.substring(it.range.last + 1).trimStart(' ', '\r', '\n', ',').lineSequence().firstOrNull()
                ?.replace(Regex("""\h+정상\h*승인\h*,?\h*$"""), "")?.trim()
        }
    if (merchant.isNullOrBlank() || merchant.length > 100 || merchant.none(Char::isLetter)) return null
    return ImportRow(key("CARD_ALERT:$identity:$postedAt"), "CARD_ALERT", merchant, occurredAt.format(importFormat), won)
}

internal fun parseCardCsv(csv: String): CardFile {
    val records = csvRecords(csv.removePrefix("\uFEFF"))
    val header = records.firstOrNull()?.map { it.trim().lowercase() }.orEmpty()
    val dateColumn = header.indexOfFirst { it in listOf("date", "거래일시", "이용일시", "날짜") }
    val merchantColumn = header.indexOfFirst { it in listOf("merchant", "가맹점", "가맹점명") }
    val amountColumn = header.indexOfFirst { it in listOf("amount", "금액", "승인금액", "이용금액") }
    require(minOf(dateColumn, merchantColumn, amountColumn) >= 0) { "CSV에 거래일시, 가맹점, 금액 열이 필요합니다." }
    val fingerprint = key(records.joinToString("\u001e") { fields ->
        fields.joinToString("") { field -> field.length.toString() + ":" + field }
    })
    var skipped = 0
    val rows = records.drop(1).mapIndexedNotNull { index, fields ->
        val date = parseImportDate(fields.getOrNull(dateColumn).orEmpty())
        val merchant = fields.getOrNull(merchantColumn)?.trim().orEmpty()
        val value = fields.getOrNull(amountColumn)?.let(::amount)
        if (date == null || merchant.isBlank() || merchant.length > 100 || value == null) {
            skipped++
            null
        } else ImportRow(key("CSV:$fingerprint:$index"), "CSV_IMPORT", merchant, date, value)
    }
    return CardFile(rows, skipped)
}

private fun parseImportDate(text: String): String? {
    val value = text.trim()
    return runCatching { LocalDateTime.parse(value.replace(' ', 'T')).format(importFormat) }.getOrNull()
        ?: runCatching { LocalDate.parse(value).atStartOfDay().format(importFormat) }.getOrNull()
}

private fun csvRecords(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    val fields = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var closedQuote = false
    var i = 0
    fun finishField() {
        fields += field.toString()
        field.clear()
        closedQuote = false
    }
    fun finishRow() {
        finishField()
        if (fields.any(String::isNotBlank)) rows += fields.toList()
        fields.clear()
        require(rows.size <= 501) { "한 파일에 최대 500개 거래를 가져올 수 있습니다." }
    }
    while (i < text.length) {
        val char = text[i++]
        if (quoted) {
            if (char == '"' && text.getOrNull(i) == '"') { field.append('"'); i++ }
            else if (char == '"') { quoted = false; closedQuote = true }
            else field.append(char)
        } else when (char) {
            ',' -> finishField()
            '\r', '\n' -> {
                if (char == '\r' && text.getOrNull(i) == '\n') i++
                finishRow()
            }
            '"' -> {
                require(field.isEmpty() && !closedQuote) { "CSV 인용부호를 확인하세요." }
                quoted = true
            }
            else -> {
                require(!closedQuote) { "CSV 인용부호를 확인하세요." }
                field.append(char)
            }
        }
    }
    require(!quoted) { "CSV 인용부호가 닫히지 않았습니다." }
    if (field.isNotEmpty() || fields.isNotEmpty() || closedQuote) finishRow()
    return rows
}

private fun readCsv(context: Context, uri: Uri): CardFile {
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        ByteArrayOutputStream().use { output ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 1_000_000) { "CSV 파일은 1MB 이하여야 합니다." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    } ?: throw IllegalArgumentException("파일을 열 수 없습니다.")
    val decoded = runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrElse { bytes.toString(charset("MS949")) }
    return parseCardCsv(decoded)
}

internal object CardInbox {
    private fun prefs(context: Context) = context.getSharedPreferences("card-imports", Context.MODE_PRIVATE)
    val updates = kotlinx.coroutines.flow.MutableStateFlow(0)
    val saved = kotlinx.coroutines.flow.MutableStateFlow(0)
    fun ledger(context: Context) = prefs(context).getLong("ledger", 0)
    fun selectedLedger(context: Context) = prefs(context).getLong("selected-ledger", 0)
    fun selectLedger(context: Context, ledger: Long) {
        prefs(context).edit().putLong("selected-ledger", ledger).apply()
    }
    fun packageName(context: Context) = prefs(context).getString("package", "").orEmpty()
    fun configure(context: Context, ledger: Long, pkg: String) {
        val changed = ledger(context) != ledger || packageName(context) != pkg
        prefs(context).edit().putLong("ledger", ledger).putString("package", pkg).apply {
            if (changed) remove("auto-save")
        }.apply()
    }
    fun autoSaveRule(context: Context): CardAutoSaveRule? =
        if (packageName(context) == KB_PAY_PACKAGE) prefs(context).getString("auto-save", null)
            ?.let { Gson().fromJson(it, CardAutoSaveRule::class.java) } else null
    fun setAutoSaveRule(context: Context, rule: CardAutoSaveRule?) {
        prefs(context).edit().putString("auto-save", rule?.let { Gson().toJson(it) }).apply()
    }
    fun eligible(context: Context, rule: CardAutoSaveRule): List<ImportRow> {
        val review = prefs(context).getStringSet("review-${rule.ledger}", emptySet()).orEmpty()
        return rows(context, rule.ledger).filter { it.id !in review }
    }
    @Synchronized
    fun requireReview(context: Context, ledger: Long, id: String) {
        val key = "review-$ledger"
        prefs(context).edit().putStringSet(key, prefs(context).getStringSet(key, emptySet()).orEmpty()
            .filterTo(mutableSetOf()) { current -> rows(context, ledger).any { it.id == current } } + id).apply()
    }
    @Synchronized
    fun rows(context: Context, ledger: Long): List<ImportRow> =
        prefs(context).getString("rows-$ledger", null)?.let { Gson().fromJson(it, Array<ImportRow>::class.java).toList() }.orEmpty()
    @Synchronized
    fun add(context: Context, ledger: Long, row: ImportRow) {
        val rows = rows(context, ledger)
        if (rows.any { it.id == row.id }) return
        save(context, ledger, (listOf(row) + rows).take(100))
    }
    @Synchronized
    fun remove(context: Context, ledger: Long, id: String) = save(context, ledger, rows(context, ledger).filterNot { it.id == id })
    private fun save(context: Context, ledger: Long, rows: List<ImportRow>) {
        prefs(context).edit().putString("rows-$ledger", Gson().toJson(rows)).apply()
        updates.value++
    }
}

class CardAlertListener : NotificationListenerService() {
    override fun onListenerConnected() = scheduleCardAutoSave(this)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val ledger = CardInbox.ledger(this)
        if (ledger == 0L || ledger != CardInbox.selectedLedger(this) || sbn.packageName != CardInbox.packageName(this)) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = sbn.notification.extras
        val text = listOfNotNull(extras.getCharSequence(Notification.EXTRA_TITLE),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            .map(CharSequence::toString).distinct().joinToString("\n")
        parseCardNotification(sbn.key, text, sbn.postTime)?.let {
            CardInbox.add(this, ledger, it)
            scheduleCardAutoSave(this)
        }
    }
}

@Composable
internal fun CardImportScreen(state: UiState, vm: MoneybookViewModel, close: () -> Unit) {
    val context = LocalContext.current
    val ledger = checkNotNull(state.auth).ledgerId
    val update by CardInbox.updates.collectAsState()
    val alerts = remember(ledger, update) { CardInbox.rows(context, ledger) }
    val scope = rememberCoroutineScope()
    var pkg by remember { mutableStateOf(if (CardInbox.ledger(context) == ledger) CardInbox.packageName(context) else "") }
    var file by remember { mutableStateOf<CardFile?>(null) }
    var row by remember { mutableStateOf<ImportRow?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var auto by remember { mutableStateOf(CardInbox.autoSaveRule(context)?.takeIf { it.ledger == ledger }) }
    var autoPayment by remember { mutableStateOf(auto?.payment?.toString()) }
    var autoCategory by remember { mutableStateOf(auto?.category?.toString()) }
    val cardPayments = state.payments.filter { it.type in setOf("CREDIT_CARD", "DEBIT_CARD") }
        .associate { it.id.toString() to it.name }
    val expenseCategories = state.categories.filter { it.type == "EXPENSE" }
        .associate { it.id.toString() to it.name }
    var loading by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !loading) {
            loading = true
            error = null
            file = null
            scope.launch {
                try { file = withContext(Dispatchers.IO) { readCsv(context, uri) } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (bad: IllegalArgumentException) { error = bad.message ?: "CSV 형식을 확인하세요." }
                catch (_: Exception) { error = "CSV를 읽지 못했습니다." }
                finally { loading = false }
            }
        }
    }
    val selected = row
    if (selected != null) {
        key(selected.id) {
            ReceiptScreen(state, vm, selected, onSaved = {
                if (selected.source == "CARD_ALERT") CardInbox.remove(context, ledger, selected.id)
                else file = file?.copy(rows = file?.rows.orEmpty().filterNot { it.id == selected.id })
            }) { row = null }
        }
        return
    }
    AlertDialog(onDismissRequest = close, title = { Text("카드 거래 가져오기") }, text = {
        Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("카드 명세서 CSV", style = MaterialTheme.typography.titleMedium)
            Text("거래일시, 가맹점, 금액이 있는 파일을 선택하세요.")
            Button({ picker.launch(arrayOf("*/*")) }, enabled = !loading) { Text("CSV 선택") }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            file?.let { result -> Text("검토 대기 "+result.rows.size+"건 · 건너뜀 "+result.skipped+"건") }
            file?.rows.orEmpty().forEach { item ->
                TextButton({ row = item }) { Text(item.merchant + " · " + won(item.amount)) }
            }
            HorizontalDivider()
            Text("카드 승인 알림", style = MaterialTheme.typography.titleMedium)
            Text("지정한 앱의 승인 알림에서 가맹점과 금액만 이 기기에 보관합니다. 저장은 검토 후에 진행됩니다.")
            OutlinedTextField(pkg, { pkg = it.take(180) }, label = { Text("카드 앱 패키지") }, singleLine = true)
            TextButton(onClick = {
                CardInbox.configure(context, ledger, pkg.trim())
                auto = CardInbox.autoSaveRule(context)?.takeIf { it.ledger == ledger }
                status = "수집 앱을 저장했습니다."
            }, enabled = Regex("""[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+""").matches(pkg.trim())) { Text("수집 앱 지정") }
            TextButton({ context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("알림 접근 설정 열기") }
            if (CardInbox.ledger(context) == ledger) TextButton({
                CardInbox.configure(context, 0, "")
                auto = null
                status = "수집을 중단했습니다."
            }) { Text("수집 중단") }
            if (CardInbox.packageName(context) == KB_PAY_PACKAGE && CardInbox.ledger(context) == ledger &&
                state.ledger?.shared != true
            ) {
                Text("KB Pay 승인 자동 저장", style = MaterialTheme.typography.titleMedium)
                Text("선택한 카드와 지출 카테고리로 저장합니다. 중복 후보가 있으면 검토 목록에 남깁니다.")
                ReceiptChoice("자동 저장 결제수단", autoPayment, cardPayments) { autoPayment = it }
                ReceiptChoice("자동 저장 카테고리", autoCategory, expenseCategories) { autoCategory = it }
                Button(enabled = autoPayment in cardPayments && autoCategory in expenseCategories, onClick = {
                    auto = CardAutoSaveRule(ledger, checkNotNull(autoPayment).toLong(), checkNotNull(autoCategory).toLong())
                    CardInbox.setAutoSaveRule(context, auto)
                    scheduleCardAutoSave(context)
                }) { Text(if (auto == null) "자동 저장 켜기" else "자동 저장 설정 변경") }
                if (auto != null) TextButton({
                    auto = null
                    CardInbox.setAutoSaveRule(context, null)
                }) { Text("자동 저장 끄기") }
            }
            status?.let { Text(it) }
            Text("카드 알림 " + alerts.size + "건")
            alerts.forEach { item ->
                TextButton({ row = item }) { Text(item.merchant + " · " + won(item.amount)) }
            }
        }
    }, confirmButton = { TextButton(close) { Text("닫기") } })
}
