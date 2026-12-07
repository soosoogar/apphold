package com.example.moneybook
import com.google.gson.annotations.SerializedName
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.time.OffsetDateTime

data class AuthRequest(val email:String,val password:String,val nickname:String?=null)
data class AuthResponse(val accessToken:String,val memberId:Long,val ledgerId:Long,val nickname:String)
data class LedgerChoice(val id: Long, val name: String, val shared: Boolean, val role: String)
data class LedgerInvite(val code: String, val expiresAt: String, val role: String)
data class LedgerParticipant(val id: Long, val nickname: String, val role: String)
data class Category(val id:Long,val type:String,val name:String)
data class PaymentMethod(val id:Long,val type:String,val name:String,val balance:Long,val linkedAccountId:Long?)
data class MoneyTx(
    val id: Long, val type: String, val amount: Long, val occurredAt: String, val categoryId: Long?,
    val paymentMethodId: Long, val merchant: String?, val memo: String?, val version: Long,
    val destinationPaymentMethodId: Long?, val feeAmount: Long, val deletedAt: String? = null
)
data class Summary(val income:Long,val expense:Long,val balance:Long)
data class DailyTotals(val date: String, val income: Long, val expense: Long, val transfers: Int, val count: Int)
data class TransactionPage(val items: List<MoneyTx>, val page: Int, val total: Long, val hasNext: Boolean)
data class LinkedReceipt(val id: Long, val merchant: String?, val amount: Long, val occurredAt: String, val source: String?)
data class TransactionDetail(
    val transaction: MoneyTx,
    val paymentName: String?,
    val destinationPaymentName: String?,
    val debitAccountName: String?,
    val categoryName: String?,
    val receipts: List<LinkedReceipt>, val hasSettlement: Boolean = false
)
data class CategoryCreate(val type:String,val name:String,val icon:String="label",val color:String="#4F7664")
data class PaymentCreate(val type:String,val name:String,val balance:Long,val linkedAccountId:Long? = null)
data class PaymentEdit(val name: String, val linkedAccountId: Long?)
data class CategoryEdit(val name: String)
data class TxCreate(val type:String,val amount:Long,val occurredAt:String,val categoryId:Long,val paymentMethodId:Long,val merchant:String?,val memo:String?)
data class TxEdit(val transaction: TxCreate, val version: Long)
data class TransferRequest(
    val amount: Long, val feeAmount: Long, val occurredAt: String,
    val fromPaymentMethodId: Long, val toPaymentMethodId: Long, val memo: String?
)
data class TransferEdit(val transfer: TransferRequest, val version: Long)

interface MoneybookApi {
 @GET("api/v1/ledgers") suspend fun ledgers(): List<LedgerChoice>
 @Streaming
 @GET("api/v1/ledgers/{id}/backup") suspend fun ledgerBackup(@Path("id") id: Long): ResponseBody
 @POST("api/v1/ledgers/restore")
 suspend fun restoreLedger(@Header("Idempotency-Key") client: String, @Body data: RequestBody): LedgerChoice
 @GET("api/v1/ledgers/{id}/transaction-audit")
 suspend fun transactionAudit(@Path("id") id: Long, @Query("before") before: Long?): AuditPage
 @GET("api/v1/ledgers/{id}/settlements") suspend fun settlements(@Path("id") id: Long): List<SettlementPlan>
 @POST("api/v1/ledgers/{id}/settlements")
 suspend fun createSettlement(@Path("id") id: Long, @Body request: SettlementCreate): SettlementPlan
 @PUT("api/v1/ledgers/{id}/settlements/{plan}/shares/{member}/status")
 suspend fun settlementStatus(@Path("id") id: Long, @Path("plan") plan: Long, @Path("member") member: Long,
                              @Body request: Map<String, String>): Unit
 @DELETE("api/v1/ledgers/{id}/settlements/{plan}")
 suspend fun cancelSettlement(@Path("id") id: Long, @Path("plan") plan: Long): Unit
 @POST("api/v1/ledgers/shared") suspend fun createShared(@Body request: Map<String, String>): LedgerChoice
 @POST("api/v1/ledgers/join") suspend fun joinShared(@Body request: Map<String, String>): LedgerChoice
 @POST("api/v1/ledgers/{id}/invitations")
 suspend fun invite(@Path("id") id: Long, @Body request: Map<String, String>): LedgerInvite
 @GET("api/v1/ledgers/{id}/members") suspend fun participants(@Path("id") id: Long): List<LedgerParticipant>
 @PUT("api/v1/ledgers/{id}/members/{member}")
 suspend fun updateRole(@Path("id") id: Long, @Path("member") member: Long, @Body request: Map<String, String>): Unit
 @DELETE("api/v1/ledgers/{id}/members/{member}")
 suspend fun removeParticipant(@Path("id") id: Long, @Path("member") member: Long): Unit
 @PUT("api/v1/ledgers/{id}/recurring-rules/{rule}")
 suspend fun editRecurring(@Path("id") id: Long, @Path("rule") rule: Long, @Body request: RecurringRequest): Unit
 @DELETE("api/v1/ledgers/{id}/recurring-rules/{rule}")
 suspend fun deleteRecurring(@Path("id") id: Long, @Path("rule") rule: Long): Unit
 @GET("api/v1/ledgers/{id}/alerts")
 suspend fun alerts(@Path("id") id: Long, @Query("after") after: Long): List<PlanningAlert>
 @PUT("api/v1/ledgers/{id}/alerts/device")
 suspend fun registerPush(@Path("id") id: Long, @Body token: Map<String, String>): Unit
 @GET("api/v1/ledgers/{id}/budgets/{month}/status")
 suspend fun budgets(@Path("id") id: Long, @Path("month") month: String): List<BudgetStatus>
 @PUT("api/v1/ledgers/{id}/budgets/{month}")
 suspend fun saveBudget(@Path("id") id: Long, @Path("month") month: String, @Body request: BudgetRequest): Unit
 @GET("api/v1/ledgers/{id}/analytics")
 suspend fun analytics(@Path("id") id: Long, @Query("month") month: String, @Query("months") months: Int): SpendingReport
 @GET("api/v1/ledgers/{id}/recurring-rules")
 suspend fun recurring(@Path("id") id: Long): List<RecurringRule>
 @POST("api/v1/ledgers/{id}/recurring-rules")
 suspend fun addRecurring(@Path("id") id: Long, @Body request: RecurringRequest): Unit
 @PATCH("api/v1/ledgers/{id}/recurring-rules/{rule}")
 suspend fun recurringState(@Path("id") id: Long, @Path("rule") rule: Long, @Body body: Map<String, Boolean>): Unit
 @POST("api/v1/ledgers/{id}/recurring-rules/{rule}/confirm")
 suspend fun confirmRecurring(@Path("id") id: Long, @Path("rule") rule: Long, @Body body: Map<String, String>): Unit
 @GET("api/v1/ledgers/{id}/calendar")
 suspend fun calendar(@Path("id") id: Long, @Query("month") month: String): List<DailyTotals>
 @GET("api/v1/ledgers/{id}/transactions/search")
 suspend fun searchTransactions(
     @Path("id") id: Long, @Query("from") from: String?, @Query("to") to: String?,
     @Query("q") keyword: String?, @Query("type") type: String?, @Query("categoryId") categoryId: Long?,
     @Query("paymentMethodId") paymentMethodId: Long?, @Query("order") order: String, @Query("page") page: Int
 ): TransactionPage
 @PATCH("api/v1/categories/{id}")
 suspend fun editCategory(@Path("id") id:Long,@Body body:CategoryEdit):Category
 @PATCH("api/v1/payment-methods/{id}")
 suspend fun editPayment(@Path("id") id:Long,@Body body:PaymentEdit):PaymentMethod
 @PATCH("api/v1/transactions/{id}")
 suspend fun editTransaction(@Path("id") id: Long, @Body request: TxEdit,
                             @Header("Idempotency-Key") clientId: String): MoneyTx
 @DELETE("api/v1/transactions/{id}")
 suspend fun deleteTransaction(@Path("id") id: Long, @Query("version") version: Long): Unit
 @POST("api/v1/ledgers/{id}/transfers")
 suspend fun addTransfer(@Path("id") id: Long, @Body request: TransferRequest,
                         @Header("Idempotency-Key") clientId: String): MoneyTx
 @PATCH("api/v1/transfers/{id}")
 suspend fun editTransfer(@Path("id") id: Long, @Body request: TransferEdit,
                          @Header("Idempotency-Key") clientId: String): MoneyTx
 @GET("api/v1/transactions/{id}")
 suspend fun transactionDetail(@Path("id") id: Long): TransactionDetail
 @POST("api/v1/ledgers/{id}/receipts/candidates")
 suspend fun receiptCandidates(@Path("id") id:Long,@Body details:ReceiptDetails):List<ReceiptCandidate>
 @POST("api/v1/ledgers/{id}/receipts")
 suspend fun confirmReceipt(@Path("id") id:Long,@Body receipt:ReceiptConfirm):ReceiptResult
 @POST("api/v1/auth/signup") suspend fun signup(@Body body:AuthRequest):AuthResponse
 @POST("api/v1/auth/login") suspend fun login(@Body body:AuthRequest):AuthResponse
 @GET("api/v1/ledgers/{id}/categories") suspend fun categories(@Path("id") id:Long):List<Category>
 @POST("api/v1/ledgers/{id}/categories") suspend fun addCategory(@Path("id") id:Long,@Body body:CategoryCreate):Category
 @GET("api/v1/ledgers/{id}/payment-methods") suspend fun payments(@Path("id") id:Long):List<PaymentMethod>
 @POST("api/v1/ledgers/{id}/payment-methods") suspend fun addPayment(@Path("id") id:Long,@Body body:PaymentCreate):PaymentMethod
 @GET("api/v1/ledgers/{id}/transactions") suspend fun transactions(
     @Path("id") id: Long, @Query("month") month: String
 ): List<MoneyTx>
 @POST("api/v1/ledgers/{id}/transactions") suspend fun addTransaction(
     @Path("id") id: Long, @Header("Idempotency-Key") clientId: String, @Body body: TxCreate
 ): MoneyTx
 @GET("api/v1/ledgers/{id}/summary") suspend fun summary(@Path("id") id:Long,@Query("month") month:String):Summary
}
object ApiFactory {
 fun create(token:()->String?):MoneybookApi { val client=OkHttpClient.Builder().addInterceptor{chain->val b=chain.request().newBuilder();token()?.let{b.header("Authorization","Bearer $it")};chain.proceed(b.build())}.build();return Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL).client(client).addConverterFactory(GsonConverterFactory.create()).build().create(MoneybookApi::class.java) }
}
