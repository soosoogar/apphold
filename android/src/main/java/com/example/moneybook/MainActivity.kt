package com.example.moneybook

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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.YearMonth
import java.text.NumberFormat
import java.util.Locale

data class UiState(val auth:AuthResponse?=null,val categories:List<Category> = emptyList(),val payments:List<PaymentMethod> = emptyList(),val transactions:List<MoneyTx> = emptyList(),val summary:Summary=Summary(0,0,0),val loading:Boolean=false,val error:String?=null)

class MoneybookViewModel:ViewModel(){
 var state by mutableStateOf(UiState()); private var token:String?=null; private val api=ApiFactory.create{token}
 fun authenticate(email:String,password:String,nickname:String,signup:Boolean)=viewModelScope.launch{runCatching{state=state.copy(loading=true,error=null);if(signup)api.signup(AuthRequest(email,password,nickname)) else api.login(AuthRequest(email,password))}.onSuccess{token=it.accessToken;state=state.copy(auth=it,loading=false);refresh()}.onFailure{fail(it)}}
 fun refresh()=viewModelScope.launch{val id=state.auth?.ledgerId?:return@launch;runCatching{val c=api.categories(id);val p=api.payments(id);val t=api.transactions(id);val s=api.summary(id,YearMonth.now().toString());UiState(state.auth,c,p,t,s)}.onSuccess{state=it}.onFailure{fail(it)}}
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
 internal suspend fun alerts(after: Long) = api.alerts(ledgerId(), after)
 internal suspend fun registerPush(token: String) = api.registerPush(ledgerId(), mapOf("token" to token))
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
     api.editTransaction(transaction.id, TxEdit(request, transaction.version))
     refresh()
 }

 suspend fun saveTransfer(transaction: MoneyTx?, request: TransferRequest) {
     if (transaction == null) api.addTransfer(ledgerId(), request)
     else api.editTransfer(transaction.id, TransferEdit(request, transaction.version))
     refresh()
 }
 suspend fun receiptCandidates(details: ReceiptDetails) = api.receiptCandidates(ledgerId(), details)
 suspend fun confirmReceipt(receipt: ReceiptConfirm) = api.confirmReceipt(ledgerId(), receipt).also { refresh() }
 suspend fun addCashWallet(name: String): PaymentMethod =
     api.addPayment(ledgerId(), PaymentCreate("CASH", name, 0)).also { refresh() }
 suspend fun saveCategory(existing: Category?, type: String, name: String) {
     if (existing == null) api.addCategory(ledgerId(), CategoryCreate(type, name))
     else api.editCategory(existing.id, CategoryEdit(name))
     refresh()
 }
 fun addTx(type:String,amount:Long,category:Long,payment:Long,merchant:String,memo:String)=viewModelScope.launch{runCatching{api.addTransaction(state.auth!!.ledgerId,TxCreate(type,amount,OffsetDateTime.now().toString(),category,payment,merchant.ifBlank{null},memo.ifBlank{null}))}.onSuccess{refresh()}.onFailure{fail(it)}}
 private fun fail(t:Throwable){state=state.copy(loading=false,error=t.message?:"요청에 실패했습니다.")}
}

class MainActivity:ComponentActivity(){override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF276749),secondary=Color(0xFFE07A5F),background=Color(0xFFF5F7F4))){MoneybookApp()}}}}

@Composable fun MoneybookApp(vm:MoneybookViewModel= viewModel()) {
    val s = vm.state
    s.auth?.let { ReceivePlanningAlerts(it.ledgerId, vm) }
    Surface(Modifier.fillMaxSize()) {
        if (s.auth == null) LoginScreen(s.loading, s.error, vm::authenticate) else HomeScreen(s, vm)
    }
}

@Composable fun LoginScreen(loading:Boolean,error:String?,submit:(String,String,String,Boolean)->Unit){var email by remember{mutableStateOf("")};var password by remember{mutableStateOf("")};var nickname by remember{mutableStateOf("")};var signup by remember{mutableStateOf(false)};Column(Modifier.fillMaxSize().padding(28.dp),verticalArrangement=Arrangement.Center){Text("모아가계부",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary);Text("오늘의 돈 흐름을 가볍게 모아보세요",modifier=Modifier.padding(bottom=28.dp));OutlinedTextField(email,{email=it},label={Text("이메일")},modifier=Modifier.fillMaxWidth());OutlinedTextField(password,{password=it},label={Text("비밀번호 (8자 이상)")},visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth().padding(top=10.dp));if(signup)OutlinedTextField(nickname,{nickname=it},label={Text("닉네임")},modifier=Modifier.fillMaxWidth().padding(top=10.dp));error?.let{Text(it,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(top=10.dp))};Button({submit(email,password,nickname,signup)},enabled=!loading,modifier=Modifier.fillMaxWidth().padding(top=20.dp)){Text(if(signup)"계정 만들기" else "로그인")};TextButton({signup=!signup},modifier=Modifier.align(Alignment.CenterHorizontally)){Text(if(signup)"이미 계정이 있어요" else "처음이신가요? 회원가입")}}}

@Composable
fun HomeScreen(s: UiState, vm: MoneybookViewModel) {
    var dialog by remember { mutableStateOf<String?>(null) }
    var transaction by remember { mutableStateOf<MoneyTx?>(null) }
    var edit by remember { mutableStateOf<TransactionDetail?>(null) }
    var paymentEdit by remember { mutableStateOf<PaymentMethod?>(null) }
    var categoryEdit by remember { mutableStateOf<Category?>(null) }
    var browsing by remember { mutableStateOf<String?>(null) }
    if (browsing == "planning") {
        PlanningScreen(s, vm) { browsing = null; vm.refresh() }
    } else if (browsing != null) {
        TransactionBrowse(s, vm, browsing == "calendar", { browsing = null }) { transaction = it }
    } else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
        Text("${s.auth?.nickname}님의 가계부", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Amount("수입", s.summary.income, Color(0xFF276749))
            Amount("지출", s.summary.expense, Color(0xFFE05252))
            Amount("수입−지출", s.summary.balance, Color.DarkGray)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ dialog = "tx" }, enabled = s.categories.isNotEmpty() && s.payments.isNotEmpty()) {
                Text("수입·지출 등록")
            }
            OutlinedButton({ dialog = "payments" }) { Text("결제수단") }
            OutlinedButton({ dialog = "category" }) { Text("카테고리") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ dialog = "receipt" }) { Text("영수증 등록") }
            OutlinedButton({ dialog = "transfer" }) { Text("이체 등록") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ browsing = "calendar" }) { Text("캘린더") }
            OutlinedButton({ browsing = "search" }) { Text("거래 검색") }
            OutlinedButton({ browsing = "planning" }) { Text("예산·통계") }
        }
        OutlinedButton({ dialog = "imports" }) { Text("카드 거래 가져오기") }
        Text("최근 내역", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (s.transactions.isEmpty()) {
            Text("아직 거래가 없어요. 첫 거래를 기록해 보세요.", color = Color.Gray)
        } else {
            LazyColumn {
                items(s.transactions, key = { it.id }) { item ->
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
    when (dialog) {
        "receipt" -> ReceiptScreen(s, vm) { dialog = null }
        "imports" -> CardImportScreen(s, vm) { dialog = null }
        "payments" -> PaymentBalances(s.payments, { dialog = null }, { paymentEdit = null; dialog = "payment" }) {
            paymentEdit = it
            dialog = "payment"
        }
        "payment" -> PaymentEditor(s.payments, paymentEdit, vm) { dialog = "payments" }
        "category" -> CategoryList(s.categories, { dialog = null }, { categoryEdit = null; dialog = "category-editor" }) {
            categoryEdit = it
            dialog = "category-editor"
        }
        "category-editor" -> CategoryEditor(categoryEdit, vm) { dialog = "category" }
        "tx" -> TxDialog(s.categories, s.payments, { dialog = null }, vm::addTx)
        "transfer" -> TransactionEditor(s, vm, null) { dialog = null }
    }
    transaction?.let { item ->
        TransactionDetails(item.id, vm, { transaction = null }) { details ->
            transaction = null
            edit = details
        }
    }
    edit?.let { TransactionEditor(s, vm, it) { edit = null; browsing = null } }
}
@Composable fun Amount(label:String,value:Long,color:Color){Column{Text(label,color=Color.Gray);Text(won(value),fontWeight=FontWeight.Bold,color=color)}}
fun won(v:Long)=NumberFormat.getCurrencyInstance(Locale.KOREA).format(v)

@Composable
fun TxDialog(categories:List<Category>,payments:List<PaymentMethod>,close:()->Unit,save:(String,Long,Long,Long,String,String)->Unit) {
 var type by remember { mutableStateOf("EXPENSE") }; var amount by remember { mutableStateOf("") }; var merchant by remember { mutableStateOf("") }; var memo by remember { mutableStateOf("") }
 val cs=categories.filter { it.type==type }; var ci by remember(type) { mutableIntStateOf(0) }; var pi by remember { mutableIntStateOf(0) }
 AlertDialog(onDismissRequest=close,confirmButton={Button(onClick={if(cs.isNotEmpty()&&payments.isNotEmpty()){save(type,amount.toLongOrNull()?:0,cs[ci.coerceAtMost(cs.lastIndex)].id,payments[pi.coerceAtMost(payments.lastIndex)].id,merchant,memo);close()}},enabled=(amount.toLongOrNull()?:0)>0){Text("등록")}},dismissButton={TextButton(close){Text("취소")}},title={Text("수입·지출 등록")},text={
  LazyColumn { item {
   Row { FilterChip(type=="EXPENSE",{type="EXPENSE"},{Text("지출")}); Spacer(Modifier.width(8.dp)); FilterChip(type=="INCOME",{type="INCOME"},{Text("수입")}) }
   OutlinedTextField(amount,{amount=it.filter(Char::isDigit)},label={Text("금액")})
   Text("카테고리",modifier=Modifier.padding(top=12.dp)); cs.forEachIndexed { i,c->FilterChip(ci==i,{ci=i},{Text(c.name)},modifier=Modifier.padding(end=4.dp)) }
   Text("결제수단",modifier=Modifier.padding(top=12.dp)); payments.forEachIndexed { i,p->FilterChip(pi==i,{pi=i},{Text(p.name)},modifier=Modifier.padding(end=4.dp)) }
   OutlinedTextField(merchant,{merchant=it},label={Text("가맹점")}); OutlinedTextField(memo,{memo=it},label={Text("메모")})
  } }
 })
}
