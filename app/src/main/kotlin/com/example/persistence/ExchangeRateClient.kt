package com.example.persistence

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal data class ExchangeRateQuote(
    val base: String,
    val target: String,
    val date: String,
    val unitRate: Double,
)

internal enum class ExchangeRateErrorType {
    TIMEOUT,
    NETWORK,
    HTTP,
    INVALID_RESPONSE,
}

internal class ExchangeRateApiException(
    val type: ExchangeRateErrorType,
    val httpCode: Int? = null,
) : Exception()

internal object ExchangeRateClient {

    @Throws(ExchangeRateApiException::class)
    fun fetch(from: String, to: String): ExchangeRateQuote {
        val connection = URL("$ENDPOINT?from=$from&to=$to").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")

            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                throw ExchangeRateApiException(ExchangeRateErrorType.HTTP, responseCode)
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parse(body, from, to)
        } catch (error: ExchangeRateApiException) {
            throw error
        } catch (_: SocketTimeoutException) {
            throw ExchangeRateApiException(ExchangeRateErrorType.TIMEOUT)
        } catch (_: UnknownHostException) {
            throw ExchangeRateApiException(ExchangeRateErrorType.NETWORK)
        } catch (_: SSLException) {
            throw ExchangeRateApiException(ExchangeRateErrorType.NETWORK)
        } catch (_: IOException) {
            throw ExchangeRateApiException(ExchangeRateErrorType.NETWORK)
        } catch (_: JSONException) {
            throw ExchangeRateApiException(ExchangeRateErrorType.INVALID_RESPONSE)
        } catch (_: NumberFormatException) {
            throw ExchangeRateApiException(ExchangeRateErrorType.INVALID_RESPONSE)
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(body: String, from: String, to: String): ExchangeRateQuote {
        val json = JSONObject(body)
        val amount = json.getDouble("amount")
        val base = json.getString("base")
        val date = json.getString("date")
        val rate = json.getJSONObject("rates").getDouble(to)
        val unitRate = rate / amount
        if (
            !amount.isFinite() || amount <= 0.0 ||
            !rate.isFinite() || rate <= 0.0 || !unitRate.isFinite() ||
            !base.equals(from, ignoreCase = true) || date.isBlank()
        ) {
            throw ExchangeRateApiException(ExchangeRateErrorType.INVALID_RESPONSE)
        }
        return ExchangeRateQuote(
            base = base,
            target = to,
            date = date,
            unitRate = unitRate,
        )
    }

    private const val ENDPOINT = "https://api.frankfurter.dev/v1/latest"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
}
