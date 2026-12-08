package com.stackradar.app.data

import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

interface HhApiService {

    @GET("vacancies")
    suspend fun searchVacancies(
        @Query("text") text: String,
        @Query("area") areaId: String? = null,
        @Query("experience") experience: String? = null,
        @Query("per_page") perPage: Int = 50,
        @Query("page") page: Int = 0,
        @Query("order_by") orderBy: String = "publication_time"
    ): VacancySearchResponse

    @GET("vacancies/{id}")
    suspend fun getVacancyDetail(
        @Path("id") vacancyId: String
    ): VacancyDetailResponse

    companion object {
        private const val BASE_URL = "https://api.hh.ru/"

        fun create(): HhApiService {
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
            }

            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("User-Agent", "StackRadarAndroid/1.1 (contact@stackradar.local)")
                        .build()
                    chain.proceed(request)
                }
                .addInterceptor(logging)
                .build()

            return Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(HhApiService::class.java)
        }
    }
}
