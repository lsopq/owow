package com.example.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import retrofit2.http.Url
import java.util.concurrent.TimeUnit

interface ZakarpatApiService {
    @GET("api/options")
    suspend fun getOption(
        @Query("option_key") optionKey: String
    ): HydraOptionsResponse
}

interface TelegramPublicService {
    @GET
    suspend fun getChannelHtml(@Url url: String): ResponseBody
}

object NetworkModule {
    const val BASE_API_URL = "https://api-outage-zakarpat-energy.inneti.net/"
    const val COMMANDS_URL = "https://api-outage-zakarpat-energy.inneti.net/api/options?option_key=pw_gpv_nek_comand"
    const val IMAGE_TODAY_KEY = "pw_gpv_image_today"
    const val COMMANDS_KEY = "pw_gpv_nek_comand"
    const val TELEGRAM_PUBLIC_URL = "https://t.me/s/zakarpatenergyofficial"
    const val OFFICIAL_SCHEDULE_PAGE = "https://zakarpat.energy/customers/break-in-electricity-supply/schedule/"
    const val OFFICIAL_UPDATED_INFO_PAGE = "https://zakarpat.energy/customers/break-in-electricity-supply/updated_information/"

    val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", "SvitloWidgetAndroid/1.0")
                    .header("Accept", "application/ld+json, application/json, text/html")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    val zakarpatApiService: ZakarpatApiService by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_API_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(ZakarpatApiService::class.java)
    }

    val telegramPublicService: TelegramPublicService by lazy {
        Retrofit.Builder()
            .baseUrl("https://t.me/")
            .client(okHttpClient)
            .build()
            .create(TelegramPublicService::class.java)
    }
}
