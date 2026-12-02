package com.lactoone.marginwidget

import android.os.SystemClock
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal class BinanceClient(private val isInteractive: () -> Boolean) {
    private val http = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(1, 60, TimeUnit.SECONDS))
        .callTimeout(5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val lock = Any()
    private var activeCall: Call? = null
    private var generation = 0L
    private var serverOffsetMs = 0L
    private var serverOffsetExpiresAt = 0L

    fun newSession(): Long = synchronized(lock) { generation }

    fun pause() {
        synchronized(lock) {
            generation++
            activeCall?.cancel()
            http.connectionPool.evictAll()
        }
    }

    fun fetchBtcPrice(session: Long): Double =
        request(session, "/fapi/v2/ticker/price?symbol=BTCUSDT").getDouble("price")

    fun fetchMarginBalance(session: Long, apiKey: String, secret: String): Double {
        if (SystemClock.elapsedRealtime() >= serverOffsetExpiresAt) syncTime(session)
        return try {
            account(session, apiKey, secret)
        } catch (error: ApiException) {
            if (error.apiCode != -1021) throw error
            syncTime(session)
            account(session, apiKey, secret)
        }
    }

    private fun syncTime(session: Long) {
        val before = System.currentTimeMillis()
        val serverTime = request(session, "/fapi/v1/time").getLong("serverTime")
        val after = System.currentTimeMillis()
        serverOffsetMs = serverTime - (before + (after - before) / 2)
        serverOffsetExpiresAt = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(10)
    }

    private fun account(session: Long, apiKey: String, secret: String): Double {
        val timestamp = System.currentTimeMillis() + serverOffsetMs
        val query = "timestamp=$timestamp&recvWindow=5000"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val signature = mac.doFinal(query.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return request(session, "/fapi/v3/account?$query&signature=$signature", apiKey)
            .getDouble("totalMarginBalance")
    }

    private fun request(session: Long, path: String, apiKey: String? = null): JSONObject {
        val request = Request.Builder().url("https://fapi.binance.com$path").apply {
            if (apiKey != null) header("X-MBX-APIKEY", apiKey)
        }.build()
        val call = synchronized(lock) {
            if (session != generation || !isInteractive()) throw IOException("Refresh suspended")
            http.newCall(request).also { activeCall = it }
        }
        try {
            call.execute().use { response ->
                if (response.code == 429 || response.code == 418) {
                    val serverDelay = response.header("Retry-After")?.toLongOrNull()
                        ?.takeIf { it > 0 }?.let(TimeUnit.SECONDS::toMillis)
                    val fallback = TimeUnit.MINUTES.toMillis(if (response.code == 418) 5L else 1L)
                    throw RateLimitedException(serverDelay ?: fallback)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val apiCode = runCatching { JSONObject(body).getInt("code") }.getOrNull()
                    throw ApiException(response.code, apiCode)
                }
                return JSONObject(body)
            }
        } finally {
            synchronized(lock) {
                activeCall = null
                if (session != generation || !isInteractive()) http.connectionPool.evictAll()
            }
        }
    }

    class RateLimitedException(val delayMs: Long) : IOException("Binance request limit")
    class ApiException(val status: Int, val apiCode: Int?) : IOException("Binance HTTP $status")
}
