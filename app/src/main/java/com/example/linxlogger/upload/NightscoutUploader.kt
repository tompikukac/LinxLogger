package com.example.linxlogger.upload

import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Nightscout REST API v1 (relative paths: the server URL may include a sub-path). */
interface NightscoutApi {
    @POST("api/v1/entries")
    suspend fun postEntries(@Header("API-SECRET") secretSha1: String, @Body entries: List<NightscoutEntry>): Response<Unit>

    @GET("api/v1/status.json")
    suspend fun status(@Header("API-SECRET") secretSha1: String): Response<NightscoutStatus>
}

/**
 * Uploads to one user's Nightscout site. No HTTP logging at all: the `API-SECRET`
 * header (the secret's hash) must never end up in a log.
 */
class NightscoutUploader(
    private val config: UploadConfig,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : GlucoseUploader {

    private val secretHash = Nightscout.sha1(config.apiSecret)

    private val api: NightscoutApi = Retrofit.Builder()
        .baseUrl(config.serverUrl)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(NightscoutApi::class.java)

    override suspend fun upload(readings: List<UploadItem>): UploadResult = try {
        val entries = readings.map { Nightscout.entry(it, config.userName, zone) }
        Nightscout.resultFor(api.postEntries(secretHash, entries).code())
    } catch (e: Exception) {
        Nightscout.resultFor(e)
    }

    /** "Test connection": server status with the secret → summary or error text. */
    suspend fun testConnection(): Result<String> = try {
        val r = api.status(secretHash)
        val s = r.body()
        when {
            r.isSuccessful && s?.status == "ok" -> Result.success(
                listOfNotNull("Nightscout ${s.version ?: "?"}", s.settings?.customTitle, s.settings?.units?.let { "units $it" })
                    .joinToString(" · ")
            )
            r.isSuccessful -> Result.failure(Exception("Not a Nightscout server"))
            else -> Result.failure(Exception(
                (Nightscout.resultFor(r.code()) as? UploadResult.PermanentError)?.message ?: "HTTP ${r.code()}"
            ))
        }
    } catch (e: Exception) {
        Result.failure(Exception((Nightscout.resultFor(e) as? UploadResult.Unreachable)?.message ?: "Failed: ${e.javaClass.simpleName}"))
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
        val client: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
