package com.example.moneybook
import com.google.gson.annotations.SerializedName
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.time.OffsetDateTime

data class AuthRequest(val email:String,val password:String,val nickname:String?=null)
data class AuthResponse(val accessToken:String,val memberId:Long,val ledgerId:Long,val nickname:String)
data class Category(val id:Long,val type:String,val name:String)
data class PaymentMethod(val id:Long,val type:String,val name:String,val balance:Long)
data class MoneyTx(val id:Long,val type:String,val amount:Long,val occurredAt:String,val categoryId:Long,val paymentMethodId:Long,val merchant:String?,val memo:String?)
data class Summary(val income:Long,val expense:Long,val balance:Long)
data class LinkedReceipt(val id: Long, val merchant: String?, val amount: Long, val occurredAt: String)
data class TransactionDetail(
    val transaction: MoneyTx,
    val paymentName: String?,
    val categoryName: String?,
    val receipts: List<LinkedReceipt>
)
data class CategoryCreate(val type:String,val name:String,val icon:String="label",val color:String="#4F7664")
data class PaymentCreate(val type:String,val name:String,val balance:Long)
data class TxCreate(val type:String,val amount:Long,val occurredAt:String,val categoryId:Long,val paymentMethodId:Long,val merchant:String?,val memo:String?)

interface MoneybookApi {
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
 @GET("api/v1/ledgers/{id}/transactions") suspend fun transactions(@Path("id") id:Long):List<MoneyTx>
 @POST("api/v1/ledgers/{id}/transactions") suspend fun addTransaction(@Path("id") id:Long,@Body body:TxCreate):MoneyTx
 @GET("api/v1/ledgers/{id}/summary") suspend fun summary(@Path("id") id:Long,@Query("month") month:String):Summary
}
object ApiFactory {
 fun create(token:()->String?):MoneybookApi { val client=OkHttpClient.Builder().addInterceptor{chain->val b=chain.request().newBuilder();token()?.let{b.header("Authorization","Bearer $it")};chain.proceed(b.build())}.build();return Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL).client(client).addConverterFactory(GsonConverterFactory.create()).build().create(MoneybookApi::class.java) }
}
