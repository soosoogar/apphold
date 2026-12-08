package com.example.moneybook

import android.content.Context
import okhttp3.OkHttpClient
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.POST
import java.io.IOException

internal class SessionClient(context: Context) {
    private val store = OfflineStore(context)
    private val renewalLock = Any()
    @Volatile var session: AuthResponse? = runCatching { store.session() }.getOrNull()
        private set

    private interface RefreshApi {
        @POST("api/v1/auth/refresh")
        fun refresh(@Body request: RefreshRequest): Call<AccessToken>
    }

    private fun retrofit(client: OkHttpClient) = Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL)
        .client(client).addConverterFactory(GsonConverterFactory.create()).build()

    private val refreshApi = retrofit(OkHttpClient()).create(RefreshApi::class.java)
    val api: MoneybookApi = retrofit(OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val original = session
        if (original == null || request.url.encodedPath.startsWith("/api/v1/auth/")) {
            return@addInterceptor chain.proceed(request)
        }
        fun authorized(token: String) = request.newBuilder().header("Authorization", "Bearer $token").build()
        val response = chain.proceed(authorized(original.accessToken))
        if (response.code != 401 || original.refreshToken == null) return@addInterceptor response
        val renewed = try {
            renew(original)
        } catch (failure: IOException) {
            response.close()
            throw failure
        }
        if (renewed == null) response else {
            response.close()
            chain.proceed(authorized(renewed))
        }
    }.build()).create(MoneybookApi::class.java)

    @Synchronized
    fun install(auth: AuthResponse) {
        store.saveSession(auth)
        session = auth
    }

    @Synchronized
    fun clear(): String? {
        val token = session?.refreshToken
        session = null
        store.clearSession()
        return token
    }

    private fun renew(original: AuthResponse): String? = synchronized(renewalLock) {
        val active = session ?: return@synchronized null
        val refresh = active.refreshToken ?: return@synchronized null
        if (active.memberId != original.memberId || refresh != original.refreshToken) return@synchronized null
        if (active.accessToken != original.accessToken) return@synchronized active.accessToken
        val response = refreshApi.refresh(RefreshRequest(refresh)).execute()
        response.errorBody()?.close()
        if (response.code() >= 500 || response.code() == 429) throw IOException("세션 갱신 서버에 연결할 수 없습니다.")
        val token = response.body()?.accessToken ?: return@synchronized null
        persistRenewal(active, token)
    }

    @Synchronized
    private fun persistRenewal(active: AuthResponse, token: String): String? {
        if (session !== active) return null
        install(active.copy(accessToken = token))
        return token
    }
}
