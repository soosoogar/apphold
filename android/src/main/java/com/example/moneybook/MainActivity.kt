package com.example.moneybook

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import java.io.IOException
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

data class UiState(
    val auth: AuthResponse? = null,
    val ledger: LedgerChoice? = null,
    val categories: List<Category> = emptyList(),
    val payments: List<PaymentMethod> = emptyList(),
    val transactions: List<MoneyTx> = emptyList(),
    val summary: Summary = Summary(0, 0, 0),
    val pending: List<PendingTransaction> = emptyList(),
    val changes: List<TransactionChange> = emptyList(),
    val offline: Boolean = false,
    val needsLogin: Boolean = false,
    val syncing: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
) {
    val canWrite get() = ledger?.role != "VIEWER"
}

class MoneybookViewModel(application: Application) : AndroidViewModel(application) {
 var state by mutableStateOf(UiState())
     private set
 private val store = OfflineStore(application)
 private var cache = LedgerCache()
 private var personal: AuthResponse? = null
 private val sessions = (application as MoneybookApplication).sessions
 private val api = sessions.api
 private val syncLock = Mutex()
 private val connectivity = application.getSystemService(ConnectivityManager::class.java)
 private val networkCallback = object : ConnectivityManager.NetworkCallback() {
     override fun onAvailable(network: Network) { refresh() }
     override fun onLost(network: Network) {
         viewModelScope.launch {
             if (connectivity.activeNetwork == null) state = state.copy(offline = true)
         }
     }
 }

 init {
     try {
         sessions.session?.let(::openSession)
     } catch (failure: Exception) {
         fail(failure)
     }
     connectivity.registerDefaultNetworkCallback(networkCallback)
     refresh()
     scheduleCardAutoSave(application)
     viewModelScope.launch {
         CardInbox.saved.collect { if (it > 0) refresh(wait = true) }
     }
     viewModelScope.launch {
         while (true) {
             delay(10_000)
             if (state.auth != null &&
                 (state.offline || cache.month != month() || cache.pending.any { it.ready } ||
                     cache.changes.any { it.ready })) refresh()
         }
     }
 }

 override fun onCleared() {
     connectivity.unregisterNetworkCallback(networkCallback)
     super.onCleared()
 }

 private fun openSession(auth: AuthResponse) {
     personal = auth
     activate(personalChoice(auth))
 }

 private fun personalChoice(auth: AuthResponse) = LedgerChoice(auth.ledgerId, "개인 가계부", false, "OWNER")

 private fun activate(ledger: LedgerChoice) {
     val auth = checkNotNull(personal).copy(ledgerId = ledger.id)
     val scopedCache = store.ledger(auth)
     cache = scopedCache
     CardInbox.selectLedger(getApplication(), auth.ledgerId)
     state = UiState(auth = auth, ledger = ledger,
         needsLogin = auth.accessToken.isBlank() && auth.refreshToken == null, offline = connectivity.activeNetwork == null)
     publish()
 }

 suspend fun availableLedgers() = api.ledgers()
 fun personalLedger() = personalChoice(checkNotNull(personal))
 internal suspend fun ledgerBackup(id: Long) = api.ledgerBackup(id)
 internal suspend fun restoreLedger(id: String, data: ByteArray) =
     api.restoreLedger(id, data.toRequestBody("application/json".toMediaType()))
 suspend fun createShared(name: String) = api.createShared(mapOf("name" to name))
 suspend fun joinShared(code: String) = api.joinShared(mapOf("code" to code))
 suspend fun createInvite(id: Long, role: String) = api.invite(id, mapOf("role" to role))
 suspend fun participants(id: Long) = api.participants(id)
 internal suspend fun transactionAudit(id: Long, before: Long?) = api.transactionAudit(id, before)
 internal suspend fun settlements(ledger: Long) = api.settlements(ledger)
 internal suspend fun createSettlement(ledger: Long, request: SettlementCreate) = api.createSettlement(ledger, request)
 internal suspend fun updateSettlement(ledger: Long, plan: Long, member: Long, step: String) =
     api.settlementStatus(ledger, plan, member, mapOf("step" to step))
 internal suspend fun cancelSettlement(ledger: Long, plan: Long) = api.cancelSettlement(ledger, plan)
 suspend fun changeRole(id: Long, member: Long, role: String) = api.updateRole(id, member, mapOf("role" to role))
 suspend fun removeParticipant(id: Long, member: Long) = api.removeParticipant(id, member)

 fun selectLedger(ledger: LedgerChoice) {
     activate(ledger)
     refresh(wait = true)
 }

 fun authenticate(email: String, password: String, nickname: String, signup: Boolean) = viewModelScope.launch {
     state = state.copy(loading = true, error = null)
     try {
         val auth = if (signup) api.signup(AuthRequest(email, password, nickname))
             else api.login(AuthRequest(email, password))
         sessions.install(auth)
         openSession(auth)
         scheduleCardAutoSave(getApplication())
         refresh(wait = true)
     } catch (cancelled: CancellationException) {
         throw cancelled
     } catch (failure: Exception) {
         fail(failure)
     }
 }

 fun signOut() {
     val refreshToken = sessions.clear()
     if (refreshToken != null) viewModelScope.launch { runCatching { api.logout(RefreshRequest(refreshToken)) } }
     CardInbox.selectLedger(getApplication(), 0)
     personal = null
     cache = LedgerCache()
     state = UiState()
 }

 private fun publish() {
     val currentMonth = cache.month == month()
     state = state.copy(
         categories = cache.categories, payments = cache.payments,
         transactions = if (currentMonth) cache.transactions else emptyList(),
         summary = if (currentMonth) cache.summary else Summary(0, 0, 0),
         pending = cache.pending,
         changes = cache.changes,
     )
 }

 private fun updateCache(auth: AuthResponse, next: LedgerCache) {
     store.saveLedger(auth, next)
     cache = next
     publish()
 }

 private fun month() = YearMonth.now(ZoneId.of("Asia/Seoul")).toString()

 fun refresh(wait: Boolean = false) = viewModelScope.launch {
     val auth = state.auth ?: return@launch
     if (state.needsLogin) return@launch
     if (connectivity.activeNetwork == null) {
         state = state.copy(offline = true)
         return@launch
     }
     if (wait) syncLock.lock() else if (!syncLock.tryLock()) return@launch
     try {
         if (state.auth !== auth) return@launch
         state = state.copy(syncing = true)
         if (state.ledger?.shared == true) {
             val current = api.ledgers().find { it.id == auth.ledgerId }
             if (state.auth !== auth) return@launch
             if (current == null) {
                 selectLedger(personalChoice(checkNotNull(personal)))
                 state = state.copy(error = "공유 가계부 접근 권한이 변경됐습니다.")
                 return@launch
             }
             state = state.copy(ledger = current)
         }
         for (entry in cache.pending.filter { state.canWrite && it.ready }) {
             if (state.auth !== auth) return@launch
             try {
                 val saved = when {
                     entry.transfer != null -> api.addTransfer(auth.ledgerId, entry.transfer, entry.id)
                     entry.receipt != null -> {
                         api.confirmReceipt(auth.ledgerId, entry.receipt)
                         null
                     }
                     else -> api.addTransaction(auth.ledgerId, entry.id, checkNotNull(entry.request))
                 }
                 if (state.auth !== auth) return@launch
                 updateCache(auth, cache.copy(
                     pending = cache.pending.filterNot { it.id == entry.id },
                     transactions = if (saved != null) updatedRecent(saved.id, saved) else cache.transactions,
                 ))
             } catch (failure: HttpException) {
                 if (state.auth !== auth) return@launch
                 if (failure.code() !in listOf(400, 404, 409, 422)) throw failure
                 updateCache(auth, cache.copy(pending = cache.pending.map {
                     when {
                         it.id != entry.id -> it
                         failure.code() == 409 && entry.receipt?.checkBeforeCreate == true -> it.copy(receiptReview = true)
                         else -> it.copy(failure = "카테고리·결제수단과 입력값을 확인하세요.")
                     }
                 }))
             }
         }
         for (entry in cache.changes.filter { state.canWrite && it.ready }) {
             if (state.auth !== auth) return@launch
             synchronizeChange(auth, entry)
         }
         val id = auth.ledgerId
         val currentMonth = month()
         val categories = api.categories(id)
         val payments = api.payments(id)
         val transactions = api.transactions(id, currentMonth)
         val summary = api.summary(id, currentMonth)
         if (state.auth === auth) {
             updateCache(auth, cache.copy(
                 categories = categories, payments = payments, transactions = transactions,
                 summary = summary, month = currentMonth,
             ))
             state = state.copy(offline = false, error = null)
         }
     } catch (cancelled: CancellationException) {
         throw cancelled
     } catch (failure: Exception) {
         if (state.auth === auth) when {
             failure is IOException || failure is HttpException && (failure.code() >= 500 || failure.code() == 429) ->
                 state = state.copy(offline = true)
             failure is HttpException && failure.code() in listOf(401, 403) -> state = state.copy(needsLogin = true)
             else -> fail(failure)
         }
     } finally {
         if (state.auth === auth) state = state.copy(syncing = false)
         syncLock.unlock()
     }
 }

 private fun updatedRecent(id: Long, saved: MoneyTx?): List<MoneyTx> {
     val recent = cache.transactions.filterNot { it.id == id }
     if (saved == null || saved.deletedAt != null) return recent
     val occurred = OffsetDateTime.parse(saved.occurredAt).atZoneSameInstant(ZoneId.of("Asia/Seoul"))
     if (cache.month != YearMonth.from(occurred).toString()) return recent
     return (recent + saved).sortedByDescending { OffsetDateTime.parse(it.occurredAt).toInstant() }
 }

 private suspend fun synchronizeChange(auth: AuthResponse, entry: TransactionChange) {
     val transaction = entry.original
     try {
         val saved = when {
             entry.edit != null -> api.editTransaction(transaction.id, TxEdit(entry.edit, transaction.version), entry.id)
             entry.transfer != null ->
                 api.editTransfer(transaction.id, TransferEdit(entry.transfer, transaction.version), entry.id)
             else -> {
                 api.deleteTransaction(transaction.id, transaction.version)
                 null
             }
         }
         if (state.auth === auth) updateCache(auth, cache.copy(
             changes = cache.changes.filterNot { it.id == entry.id },
             transactions = updatedRecent(transaction.id, saved),
         ))
     } catch (failure: HttpException) {
         if (state.auth !== auth) return
         val changed = when (failure.code()) {
             409 -> entry.copy(conflict = true, server = latestTransaction(transaction.id))
             404 -> entry.copy(conflict = true)
             400 -> entry.copy(failure = "카테고리·결제수단과 입력값을 확인하세요.")
             422 -> entry.copy(failure = "정산이 연결돼 금액 변경이나 삭제를 반영하지 못했습니다.")
             else -> throw failure
         }
         if (state.auth === auth) updateCache(auth, cache.copy(changes = cache.changes.map {
             if (it.id == entry.id) changed else it
         }))
     }
 }

 private suspend fun latestTransaction(id: Long): MoneyTx? = try {
     api.transactionDetail(id).transaction
 } catch (failure: HttpException) {
     if (failure.code() == 404) null else throw failure
 }

 private fun enqueueChange(change: TransactionChange) {
     check(state.canWrite)
     val auth = checkNotNull(state.auth)
     check(cache.changes.none { it.original.id == change.original.id }) { "이미 동기화 대기 중인 거래입니다." }
     updateCache(auth, cache.copy(changes = cache.changes + change))
     refresh()
 }

 fun deleteTransaction(transaction: MoneyTx) =
     enqueueChange(TransactionChange(UUID.randomUUID().toString(), transaction))

 fun resolveChange(id: String, applyLocal: Boolean) {
     val auth = state.auth ?: return
     val change = cache.changes.firstOrNull { it.id == id && !it.ready } ?: return
     val server = change.server
     if (applyLocal && server == null) return
     try {
         val changes = cache.changes.mapNotNull {
             when {
                 it.id != id -> it
                 applyLocal && server != null -> it.copy(id = UUID.randomUUID().toString(), original = server,
                     conflict = false, server = null, failure = null)
                 else -> null
             }
         }
         val transactions = if (change.conflict && server == null)
             updatedRecent(change.original.id, null) else cache.transactions
         updateCache(auth, cache.copy(changes = changes, transactions = transactions))
         refresh()
     } catch (failure: IOException) {
         fail(failure)
     }
 }
 suspend fun savePayment(existing: PaymentMethod?, request: PaymentCreate) {
     if (existing == null) api.addPayment(ledgerId(), request)
     else api.editPayment(existing.id, PaymentEdit(request.name, request.linkedAccountId))
     refresh()
 }
 private fun ledgerId() = checkNotNull(state.auth).ledgerId
 suspend fun transactionDetail(id: Long) = api.transactionDetail(id)
 internal suspend fun budgets(month: String) = api.budgets(ledgerId(), month)
 internal suspend fun saveBudget(month: String, budget: BudgetRequest) = api.saveBudget(ledgerId(), month, budget)
 internal suspend fun analytics(month: String, months: Int) = api.analytics(ledgerId(), month, months)
 internal suspend fun recurring() = api.recurring(ledgerId())
 internal suspend fun addRecurring(rule: RecurringRequest) = api.addRecurring(ledgerId(), rule)
 internal suspend fun editRecurring(id: Long, rule: RecurringRequest) = api.editRecurring(ledgerId(), id, rule)
 internal suspend fun deleteRecurring(id: Long) = api.deleteRecurring(ledgerId(), id)
 internal suspend fun alerts(ledger: Long, after: Long) = api.alerts(ledger, after)
 internal suspend fun registerPush(ledger: Long, token: String) = api.registerPush(ledger, mapOf("token" to token))
 internal suspend fun recurringState(rule: RecurringRule, active: Boolean) =
     api.recurringState(ledgerId(), rule.id, mapOf("active" to active))
 internal suspend fun confirmRecurring(rule: RecurringRule) {
     api.confirmRecurring(ledgerId(), rule.id, mapOf("date" to rule.nextDate))
     refresh()
 }
 suspend fun calendar(month: String) = api.calendar(ledgerId(), month)
 internal suspend fun browse(filters: BrowseFilters, page: Int) = api.searchTransactions(
     ledgerId(), filters.from, filters.to, filters.keyword, filters.type,
     filters.categoryId, filters.paymentId, filters.order, page
 )
 suspend fun editTransaction(transaction: MoneyTx, request: TxCreate) {
     enqueueChange(TransactionChange(UUID.randomUUID().toString(), transaction, edit = request))
 }

 suspend fun saveTransfer(transaction: MoneyTx?, request: TransferRequest) {
     if (transaction == null) {
         enqueueCreation(PendingTransaction(UUID.randomUUID().toString(), transfer = request))
     } else enqueueChange(TransactionChange(UUID.randomUUID().toString(), transaction, transfer = request))
 }
 suspend fun receiptCandidates(details: ReceiptDetails): List<ReceiptCandidate> = try {
     api.receiptCandidates(ledgerId(), details)
 } catch (failure: IOException) {
     state = state.copy(offline = true)
     throw failure
 }
 suspend fun confirmReceipt(receipt: ReceiptConfirm) = api.confirmReceipt(ledgerId(), receipt).also { refresh() }
 fun queueReceipt(receipt: ReceiptConfirm) =
     enqueueCreation(PendingTransaction(receipt.clientId, receipt = receipt))

 fun resolveReceipt(id: String, existing: Long?) {
     val auth = checkNotNull(state.auth)
     val entry = cache.pending.firstOrNull { it.id == id && it.receiptReview } ?: return
     val receipt = checkNotNull(entry.receipt).copy(existingTransactionId = existing, checkBeforeCreate = false)
     updateCache(auth, cache.copy(pending = cache.pending.map {
         if (it.id == id) it.copy(receipt = receipt, receiptReview = false) else it
     }))
     refresh()
 }

 private fun enqueueCreation(entry: PendingTransaction) {
     check(state.canWrite)
     val auth = checkNotNull(state.auth)
     if (cache.pending.none { it.id == entry.id }) {
         updateCache(auth, cache.copy(pending = cache.pending + entry))
     }
     refresh()
 }
 suspend fun addCashWallet(name: String): PaymentMethod =
     api.addPayment(ledgerId(), PaymentCreate("CASH", name, 0)).also { refresh() }
 suspend fun saveCategory(existing: Category?, type: String, name: String) {
     if (existing == null) api.addCategory(ledgerId(), CategoryCreate(type, name))
     else api.editCategory(existing.id, CategoryEdit(name))
     refresh()
 }
 fun addTx(type: String, amount: Long, category: Long, payment: Long, merchant: String, memo: String): Boolean {
     if (state.auth == null || !state.canWrite) return false
     val request = TxCreate(type, amount, OffsetDateTime.now().toString(), category, payment,
         merchant.ifBlank { null }, memo.ifBlank { null })
     return try {
         val entry = PendingTransaction(UUID.randomUUID().toString(), request)
         enqueueCreation(entry)
         true
     } catch (failure: IOException) {
         fail(failure)
         false
     }
 }

 fun discardRejected(id: String) {
     val auth = state.auth ?: return
     try {
         updateCache(auth, cache.copy(pending = cache.pending.filterNot { it.id == id && it.failure != null }))
     } catch (failure: IOException) {
         fail(failure)
     }
 }
 private fun fail(t:Throwable){state=state.copy(loading=false,error=t.message?:"요청에 실패했습니다.")}
}

class MainActivity:ComponentActivity(){override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF276749),secondary=Color(0xFFE07A5F),background=Color(0xFFF5F7F4))){MoneybookApp()}}}}

@Composable fun MoneybookApp(vm:MoneybookViewModel= viewModel()) {
    val s = vm.state
    if (s.ledger?.shared != true) s.auth?.let { ReceivePlanningAlerts(it.ledgerId, vm) }
    Surface(Modifier.fillMaxSize()) {
        if (s.auth == null) LoginScreen(s.loading, s.error, vm::authenticate)
        else key(s.auth.memberId, s.auth.ledgerId) { HomeScreen(s, vm) }
    }
}

@Composable fun LoginScreen(loading:Boolean,error:String?,submit:(String,String,String,Boolean)->Unit){var email by remember{mutableStateOf("")};var password by remember{mutableStateOf("")};var nickname by remember{mutableStateOf("")};var signup by remember{mutableStateOf(false)};Column(Modifier.fillMaxSize().padding(28.dp),verticalArrangement=Arrangement.Center){Text("모아가계부",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary);Text("오늘의 돈 흐름을 가볍게 모아보세요",modifier=Modifier.padding(bottom=28.dp));OutlinedTextField(email,{email=it},label={Text("이메일")},modifier=Modifier.fillMaxWidth());OutlinedTextField(password,{password=it},label={Text("비밀번호 (8자 이상)")},visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth().padding(top=10.dp));if(signup)OutlinedTextField(nickname,{nickname=it},label={Text("닉네임")},modifier=Modifier.fillMaxWidth().padding(top=10.dp));error?.let{Text(it,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(top=10.dp))};Button({submit(email,password,nickname,signup)},enabled=!loading,modifier=Modifier.fillMaxWidth().padding(top=20.dp)){Text(if(signup)"계정 만들기" else "로그인")};TextButton({signup=!signup},modifier=Modifier.align(Alignment.CenterHorizontally)){Text(if(signup)"이미 계정이 있어요" else "처음이신가요? 회원가입")}}}

@Composable
fun HomeScreen(s: UiState, vm: MoneybookViewModel) {
    var dialog by remember { mutableStateOf<String?>(null) }
    var transaction by remember { mutableStateOf<MoneyTx?>(null) }
    var settlementTarget by remember { mutableStateOf<MoneyTx?>(null) }
    var conflictId by remember { mutableStateOf<String?>(null) }
    var receiptReviewId by remember { mutableStateOf<String?>(null) }
    var ledgerPicker by remember { mutableStateOf(false) }
    var backup by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<TransactionDetail?>(null) }
    var paymentEdit by remember { mutableStateOf<PaymentMethod?>(null) }
    var categoryEdit by remember { mutableStateOf<Category?>(null) }
    var browsing by remember { mutableStateOf<String?>(null) }
    if (browsing == "planning") {
        PlanningScreen(s, vm) { browsing = null; vm.refresh() }
    } else if (browsing == "audit") {
        TransactionAuditScreen(checkNotNull(s.ledger), vm) { browsing = null }
    } else if (browsing == "settlements") {
        SettlementScreen(s, vm) { browsing = null }
    } else if (browsing != null) {
        TransactionBrowse(s, vm, browsing == "calendar", { browsing = null }) { transaction = it }
    } else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val ledger = s.ledger
            Text(if (ledger != null && ledger.id != vm.personalLedger().id) ledger.name
                else "${s.auth?.nickname}님의 가계부", Modifier.weight(1f),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            TextButton(vm::signOut) { Text(if (s.needsLogin) "다시 로그인" else "로그아웃") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ ledgerPicker = true }) { Text("가계부 전환") }
            s.ledger?.takeIf { it.shared }?.let {
                Text("공유 · ${ledgerRole(it.role)}", color = MaterialTheme.colorScheme.primary)
                TextButton({ vm.refresh() }, enabled = !s.syncing && !s.needsLogin) { Text("새로고침") }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Amount("수입", s.summary.income, Color(0xFF276749))
            Amount("지출", s.summary.expense, Color(0xFFE05252))
            Amount("수입−지출", s.summary.balance, Color.DarkGray)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ dialog = "tx" }, enabled = s.canWrite && s.categories.isNotEmpty() && s.payments.isNotEmpty()) {
                Text("수입·지출 등록")
            }
            OutlinedButton({ dialog = "payments" }) { Text("결제수단") }
            OutlinedButton({ dialog = "category" }) { Text("카테고리") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ dialog = "receipt" }, enabled = s.canWrite) { Text("영수증 등록") }
            OutlinedButton({ dialog = "transfer" }, enabled = s.canWrite) { Text("이체 등록") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ browsing = "calendar" }) { Text("캘린더") }
            OutlinedButton({ browsing = "search" }) { Text("거래 검색") }
            OutlinedButton({ browsing = "planning" }) { Text("예산·통계") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ dialog = "imports" }, enabled = s.canWrite) { Text("카드 거래 가져오기") }
            if (s.ledger?.shared == true) {
                OutlinedButton({ browsing = "audit" }) { Text("감사 로그") }
                OutlinedButton({ browsing = "settlements" }) { Text("정산") }
            }
        }
        if (s.offline || s.pending.isNotEmpty() || s.changes.isNotEmpty() || s.needsLogin) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val count = s.pending.count { it.ready } + s.changes.count { it.ready }
                val conflicts = s.changes.count { it.conflict }
                val receiptReviews = s.pending.count { it.receiptReview }
                val status = when {
                    s.needsLogin -> "동기화를 계속하려면 다시 로그인하세요."
                    s.offline -> "오프라인 · 동기화 대기 ${count}건"
                    conflicts > 0 -> "동기화 충돌 ${conflicts}건"
                    receiptReviews > 0 -> "영수증 중복 확인 ${receiptReviews}건"
                    s.syncing -> "동기화 중 · 대기 ${count}건"
                    else -> "동기화 대기 ${count}건"
                }
                Text(status, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
                if (!s.needsLogin) TextButton({ vm.refresh() }, enabled = !s.syncing) { Text("다시 연결") }
            }
            if (s.offline || s.needsLogin) Text("합계와 잔액은 마지막 동기화 기준입니다.",
                style = MaterialTheme.typography.bodySmall)
        }
        Text("최근 내역", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (s.transactions.isEmpty() && s.pending.isEmpty() && s.changes.isEmpty()) {
            Text("아직 거래가 없어요. 첫 거래를 기록해 보세요.", color = Color.Gray)
        } else {
            LazyColumn {
                items(s.changes, key = { it.id }) { change ->
                    val preview = change.preview()
                    ListItem(
                        headlineContent = { Text(preview.merchant ?: preview.memo ?: "거래") },
                        supportingContent = {
                            Text(when {
                                change.conflict -> "충돌 · 서버에서 거래가 변경됨"
                                change.failure != null -> change.failure
                                change.deleting -> "삭제 · 동기화 대기"
                                else -> "수정 · 동기화 대기"
                            })
                        },
                        trailingContent = {
                            if (change.ready) Text(won(preview.amount))
                            else TextButton({ conflictId = change.id }) { Text("변경 확인") }
                        },
                    )
                    HorizontalDivider()
                }
                items(s.pending, key = { it.id }) { entry ->
                    ListItem(
                        headlineContent = { Text(entry.title) },
                        supportingContent = { Text(when {
                            entry.failure != null -> entry.failure
                            entry.receiptReview -> "카드 거래와 중복될 수 있습니다."
                            entry.transfer != null -> "이체 · 수수료 ${won(entry.transfer.feeAmount)} · 동기화 대기"
                            entry.receipt != null -> "영수증 · 동기화 대기"
                            else -> "기기에 저장됨 · 동기화 대기"
                        }) },
                        trailingContent = {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(won(entry.amount))
                                if (entry.receiptReview) TextButton({ receiptReviewId = entry.id }) { Text("중복 확인") }
                                if (entry.failure != null) TextButton({ vm.discardRejected(entry.id) }) { Text("삭제") }
                            }
                        },
                    )
                    HorizontalDivider()
                }
                val changing = s.changes.map { it.original.id }.toSet()
                items(s.transactions.filterNot { it.id in changing }, key = { it.id }) { item ->
                    val label = when (item.type) {
                        "TRANSFER" -> "이체"
                        "EXPENSE" -> "지출"
                        else -> "수입"
                    }
                    val prefix = when (item.type) {
                        "TRANSFER" -> ""
                        "EXPENSE" -> "−"
                        else -> "+"
                    }
                    ListItem(
                        modifier = Modifier.clickable { transaction = item },
                        headlineContent = { Text(item.merchant ?: item.memo ?: label) },
                        supportingContent = {
                            val date = localTime(item.occurredAt).take(10)
                            Text(if (item.type == "TRANSFER") "$date · 이체" else date)
                        },
                        trailingContent = {
                            Text(prefix + won(item.amount), color = when (item.type) {
                                "EXPENSE" -> Color(0xFFE05252)
                                "TRANSFER" -> MaterialTheme.colorScheme.onSurface
                                else -> Color(0xFF276749)
                            })
                        }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
    if (ledgerPicker) SharedLedgerPicker(s, vm, { ledgerPicker = false }) {
        ledgerPicker = false
        backup = true
    }
    if (backup) LedgerBackupDialog(s, vm, { backup = false }) { restored ->
        backup = false
        vm.selectLedger(restored)
    }
    when (dialog) {
        "receipt" -> ReceiptScreen(s, vm) { dialog = null }
        "imports" -> CardImportScreen(s, vm) { dialog = null }
        "payments" -> PaymentBalances(s.payments, s.canWrite, { dialog = null }, { paymentEdit = null; dialog = "payment" }) {
            paymentEdit = it
            dialog = "payment"
        }
        "payment" -> PaymentEditor(s.payments, paymentEdit, vm) { dialog = "payments" }
        "category" -> CategoryList(s.categories, s.canWrite, { dialog = null }, { categoryEdit = null; dialog = "category-editor" }) {
            categoryEdit = it
            dialog = "category-editor"
        }
        "category-editor" -> CategoryEditor(categoryEdit, vm) { dialog = "category" }
        "tx" -> TxDialog(s.categories, s.payments, { dialog = null }, vm::addTx)
        "transfer" -> TransactionEditor(s, vm, null) { dialog = null }
    }
    transaction?.let { item ->
        TransactionDetails(item, s, vm, { transaction = null }, { target ->
            transaction = null
            settlementTarget = target
        }) { details ->
            transaction = null
            edit = details
        }
    }
    settlementTarget?.let { target ->
        SettlementForm(target, s, vm, { settlementTarget = null }) {
            settlementTarget = null
            browsing = "settlements"
        }
    }
    s.changes.firstOrNull { it.id == conflictId }?.let { change ->
        TransactionConflict(change, s, { conflictId = null }) { applyLocal ->
            vm.resolveChange(change.id, applyLocal)
            conflictId = null
        }
    }
    s.pending.firstOrNull { it.id == receiptReviewId && it.receiptReview }?.let { entry ->
        QueuedReceiptReview(entry, vm) { receiptReviewId = null }
    }
    edit?.let { TransactionEditor(s, vm, it) { edit = null; browsing = null } }
}
@Composable fun Amount(label:String,value:Long,color:Color){Column{Text(label,color=Color.Gray);Text(won(value),fontWeight=FontWeight.Bold,color=color)}}
fun won(v:Long)=NumberFormat.getCurrencyInstance(Locale.KOREA).format(v)

@Composable
fun TxDialog(categories:List<Category>,payments:List<PaymentMethod>,close:()->Unit,save:(String,Long,Long,Long,String,String)->Boolean) {
 var type by remember { mutableStateOf("EXPENSE") }; var amount by remember { mutableStateOf("") }; var merchant by remember { mutableStateOf("") }; var memo by remember { mutableStateOf("") }
 var saveError by remember { mutableStateOf(false) }
 val cs=categories.filter { it.type==type }; var ci by remember(type) { mutableIntStateOf(0) }; var pi by remember { mutableIntStateOf(0) }
 AlertDialog(onDismissRequest=close,confirmButton={Button(onClick={
    val saved = save(type, amount.toLong(), cs[ci.coerceAtMost(cs.lastIndex)].id,
        payments[pi.coerceAtMost(payments.lastIndex)].id, merchant, memo)
    if (saved) close() else saveError = true
 },enabled=(amount.toLongOrNull()?:0)>0 && cs.isNotEmpty() && payments.isNotEmpty()){Text("등록")}},dismissButton={TextButton(close){Text("취소")}},title={Text("수입·지출 등록")},text={
  LazyColumn { item {
   Row { FilterChip(type=="EXPENSE",{type="EXPENSE"},{Text("지출")}); Spacer(Modifier.width(8.dp)); FilterChip(type=="INCOME",{type="INCOME"},{Text("수입")}) }
   OutlinedTextField(amount,{amount=it.filter(Char::isDigit)},label={Text("금액")})
   Text("카테고리",modifier=Modifier.padding(top=12.dp)); cs.forEachIndexed { i,c->FilterChip(ci==i,{ci=i},{Text(c.name)},modifier=Modifier.padding(end=4.dp)) }
   Text("결제수단",modifier=Modifier.padding(top=12.dp)); payments.forEachIndexed { i,p->FilterChip(pi==i,{pi=i},{Text(p.name)},modifier=Modifier.padding(end=4.dp)) }
   OutlinedTextField(merchant,{merchant=it},label={Text("가맹점")}); OutlinedTextField(memo,{memo=it},label={Text("메모")})
   if (saveError) Text("기기에 저장하지 못했습니다. 저장공간을 확인하세요.", color = MaterialTheme.colorScheme.error)
  } }
 })
}
