package com.example.linxlogger.upload

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Writes readings to InfluxDB 2.x (`POST /api/v2/write`, line protocol, `Authorization: Token …`).
 * No HTTP logging: the request carries the write token.
 */
class InfluxUploader(
    private val config: UploadConfig,
    private val client: OkHttpClient = sharedClient,
) : GlucoseUploader, NoteUploader {

    override suspend fun upload(readings: List<UploadItem>): UploadResult {
        if (readings.isEmpty()) return UploadResult.Success
        val code = try { write(InfluxLine.body(readings, config.userName)) } catch (e: Exception) {
            return UploadHttp.resultFor(e)
        }
        // 413: the server limits the body size — send the batch in halves (down to single readings).
        if (code == 413 && readings.size > 1) {
            val half = readings.size / 2
            val first = upload(readings.subList(0, half))
            return if (first != UploadResult.Success) first else upload(readings.subList(half, readings.size))
        }
        return InfluxLine.resultFor(code)
    }

    override suspend fun uploadNotes(points: List<NotePoint>): UploadResult {
        if (points.isEmpty()) return UploadResult.Success
        val code = try { write(InfluxLine.noteBody(points, config.userName)) } catch (e: Exception) {
            return UploadHttp.resultFor(e)
        }
        return InfluxLine.resultFor(code)
    }

    /**
     * "Test connection": an empty write. It stores nothing but checks the address, organisation,
     * bucket and that the token may write there (a write-only token can't read anything to test with).
     */
    suspend fun test(): UploadResult = try { InfluxLine.resultFor(write("")) } catch (e: Exception) { UploadHttp.resultFor(e) }

    private suspend fun write(body: String): Int = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(InfluxLine.writeUrl(config))
            .header("Authorization", "Token ${config.token}")
            .post(body.toRequestBody(TEXT))
            .build()
        client.newCall(request).execute().use { it.code }
    }

    companion object {
        private val TEXT = "text/plain; charset=utf-8".toMediaType()
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}
