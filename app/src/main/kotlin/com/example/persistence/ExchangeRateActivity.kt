package com.example.persistence

import android.content.Context
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import com.example.persistence.databinding.ActivityExchangeRateBinding
import com.google.android.material.color.MaterialColors
import java.math.BigDecimal
import java.text.DecimalFormat
import java.time.LocalDate
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future

class ExchangeRateActivity : AppCompatActivity() {

    private lateinit var binding: ActivityExchangeRateBinding
    private lateinit var currencies: List<ExchangeCurrencyChoice>
    private lateinit var fromCurrency: ExchangeCurrencyChoice
    private lateinit var toCurrency: ExchangeCurrencyChoice

    private val preferences by lazy {
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
    }
    private val requestExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "exchange-rate-request").apply { isDaemon = true }
    }
    private var requestFuture: Future<*>? = null
    private var requestGeneration = 0L
    private var currentQuote: ExchangeRateQuote? = null

    private val rateFormat = DecimalFormat("0.0000", DecimalFormatSymbols.getInstance(Locale.US))
    private val convertedAmountFormat = DecimalFormat(
        "#,##0.00####",
        DecimalFormatSymbols.getInstance(Locale.getDefault()),
    )

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppSettings.wrapWithFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppSettings.applyTheme(this)
        AppSettings.applyDarkMode(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityExchangeRateBinding.inflate(layoutInflater)
        setContentView(binding.root)

        AppSettings.applyHeaderGradient(binding.exchangeRateHeaderCard)
        applySystemBars()
        initializeCurrencies()
        setupCurrencySelectors()
        setupAmountInput()

        binding.exchangeRateBack.setOnClickListener { finish() }
        binding.exchangeRateSwapButton.setOnClickListener { swapCurrencies() }
        binding.exchangeRateRetryButton.setOnClickListener { requestRate() }

        renderQuote()
        requestRate()
    }

    override fun onDestroy() {
        requestGeneration++
        requestFuture?.cancel(true)
        requestExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun applySystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight

        val topBarPadding = (8 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.exchangeRateRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            binding.exchangeRateTopBar.updatePadding(top = bars.top + topBarPadding)
            binding.exchangeRateScroll.updatePadding(bottom = maxOf(bars.bottom, imeBottom))
            insets
        }
    }

    private fun initializeCurrencies() {
        currencies = SUPPORTED_CURRENCIES.map { definition ->
            ExchangeCurrencyChoice(
                code = definition.code,
                label = "${definition.symbol} ${getString(definition.nameRes)} (${definition.code})",
            )
        }
        fromCurrency = findCurrency(preferences.getString(KEY_FROM_CURRENCY, null))
            ?: currencies.first { it.code == DEFAULT_FROM_CURRENCY }
        toCurrency = findCurrency(preferences.getString(KEY_TO_CURRENCY, null))
            ?: currencies.first { it.code == DEFAULT_TO_CURRENCY }
    }

    private fun findCurrency(code: String?): ExchangeCurrencyChoice? =
        currencies.firstOrNull { it.code == code }

    private fun setupCurrencySelectors() {
        binding.exchangeRateFromCurrency.setAdapter(newCurrencyAdapter())
        binding.exchangeRateToCurrency.setAdapter(newCurrencyAdapter())
        binding.exchangeRateFromCurrency.setOnItemClickListener { parent, _, position, _ ->
            val selected = parent.getItemAtPosition(position) as? ExchangeCurrencyChoice
                ?: return@setOnItemClickListener
            changeCurrency(selected, payingCurrency = true)
        }
        binding.exchangeRateToCurrency.setOnItemClickListener { parent, _, position, _ ->
            val selected = parent.getItemAtPosition(position) as? ExchangeCurrencyChoice
                ?: return@setOnItemClickListener
            changeCurrency(selected, payingCurrency = false)
        }
        renderCurrencySelection()
    }

    private fun newCurrencyAdapter(): ArrayAdapter<ExchangeCurrencyChoice> =
        ArrayAdapter(this, android.R.layout.simple_list_item_1, currencies)

    private fun setupAmountInput() {
        val savedAmount = preferences.getString(KEY_AMOUNT, DEFAULT_AMOUNT) ?: DEFAULT_AMOUNT
        binding.exchangeRateAmount.setText(savedAmount)
        binding.exchangeRateAmount.doAfterTextChanged { text ->
            preferences.edit { putString(KEY_AMOUNT, text?.toString().orEmpty()) }
            updateConvertedAmount()
        }
    }

    private fun changeCurrency(selected: ExchangeCurrencyChoice, payingCurrency: Boolean) {
        val current = if (payingCurrency) fromCurrency else toCurrency
        if (selected.code == current.code) {
            renderCurrencySelection()
            return
        }
        if (payingCurrency) {
            fromCurrency = selected
        } else {
            toCurrency = selected
        }
        saveCurrencies()
        renderCurrencySelection()
        requestRate()
    }

    private fun swapCurrencies() {
        val previousFrom = fromCurrency
        fromCurrency = toCurrency
        toCurrency = previousFrom
        saveCurrencies()
        renderCurrencySelection()
        requestRate()
    }

    private fun saveCurrencies() {
        preferences.edit {
            putString(KEY_FROM_CURRENCY, fromCurrency.code)
            putString(KEY_TO_CURRENCY, toCurrency.code)
        }
    }

    private fun renderCurrencySelection() {
        binding.exchangeRateFromCurrency.setText(fromCurrency.label, false)
        binding.exchangeRateToCurrency.setText(toCurrency.label, false)
        binding.exchangeRateAmountLayout.suffixText = fromCurrency.code
    }

    private fun requestRate() {
        val generation = ++requestGeneration
        requestFuture?.cancel(true)
        val from = fromCurrency.code
        val to = toCurrency.code

        if (from == to) {
            currentQuote = ExchangeRateQuote(from, to, LocalDate.now().toString(), 1.0)
            showLoaded()
            renderQuote()
            return
        }

        currentQuote = null
        renderQuote()
        showLoading()

        if (!hasNetwork()) {
            showRequestError(getString(R.string.exchange_rate_error_no_network))
            return
        }

        requestFuture = requestExecutor.submit {
            val result = runCatching { ExchangeRateClient.fetch(from, to) }
            runOnUiThread {
                if (generation != requestGeneration || isFinishing || isDestroyed) {
                    return@runOnUiThread
                }
                result.onSuccess { quote ->
                    currentQuote = quote
                    showLoaded()
                    renderQuote()
                }.onFailure { error ->
                    showRequestError(requestErrorMessage(error))
                }
            }
        }
    }

    private fun hasNetwork(): Boolean {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork ?: return false
        return connectivity.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun showLoading() {
        binding.exchangeRateProgress.visibility = View.VISIBLE
        binding.exchangeRateStatusRow.visibility = View.VISIBLE
        binding.exchangeRateStatus.setText(R.string.exchange_rate_loading)
        binding.exchangeRateStatus.setTextColor(
            MaterialColors.getColor(
                binding.exchangeRateStatus,
                com.google.android.material.R.attr.colorOnSurfaceVariant,
            ),
        )
        binding.exchangeRateRetryButton.visibility = View.GONE
    }

    private fun showLoaded() {
        binding.exchangeRateProgress.visibility = View.GONE
        binding.exchangeRateStatusRow.visibility = View.GONE
        binding.exchangeRateRetryButton.visibility = View.GONE
    }

    private fun showRequestError(message: String) {
        binding.exchangeRateProgress.visibility = View.GONE
        binding.exchangeRateStatusRow.visibility = View.VISIBLE
        binding.exchangeRateStatus.text = message
        binding.exchangeRateStatus.setTextColor(
            MaterialColors.getColor(
                binding.exchangeRateStatus,
                androidx.appcompat.R.attr.colorError,
            ),
        )
        binding.exchangeRateRetryButton.visibility = View.VISIBLE
        AppAlert.show(binding.root, message)
    }

    private fun requestErrorMessage(error: Throwable): String {
        val apiError = error as? ExchangeRateApiException
            ?: return getString(R.string.exchange_rate_error_unknown)
        return when (apiError.type) {
            ExchangeRateErrorType.TIMEOUT -> getString(R.string.exchange_rate_error_timeout)
            ExchangeRateErrorType.NETWORK -> getString(R.string.exchange_rate_error_network)
            ExchangeRateErrorType.HTTP -> getString(
                R.string.exchange_rate_error_server,
                apiError.httpCode ?: 0,
            )
            ExchangeRateErrorType.INVALID_RESPONSE ->
                getString(R.string.exchange_rate_error_response)
        }
    }

    private fun renderQuote() {
        val from = fromCurrency.code
        val to = toCurrency.code
        val unavailable = getString(R.string.exchange_rate_not_available)
        val quote = currentQuote
        val directRate = quote?.let { rateFormat.format(it.unitRate) } ?: unavailable
        val inverseRate = quote?.let { rateFormat.format(1.0 / it.unitRate) } ?: unavailable
        val directText = getString(R.string.exchange_rate_rate_format, from, directRate, to)
        val inverseText = getString(R.string.exchange_rate_rate_format, to, inverseRate, from)
        val date = quote?.date ?: unavailable

        binding.exchangeRateHeaderRate.text = directText
        binding.exchangeRateHeaderDate.text = getString(R.string.exchange_rate_data_date, date)
        binding.exchangeRateDirectRate.text = directText
        binding.exchangeRateInverseRate.text = inverseText
        binding.exchangeRateResultDate.text = date
        updateConvertedAmount()
    }

    private fun updateConvertedAmount() {
        val rawAmount = binding.exchangeRateAmount.text?.toString()?.trim().orEmpty()
        val unavailable = getString(R.string.exchange_rate_not_available)
        if (rawAmount.isEmpty()) {
            binding.exchangeRateAmountLayout.error = null
            binding.exchangeRateConvertedAmount.text = getString(
                R.string.exchange_rate_amount_format,
                unavailable,
                toCurrency.code,
            )
            return
        }

        val amount = rawAmount.toBigDecimalOrNull()
        if (amount == null || amount.signum() < 0) {
            binding.exchangeRateAmountLayout.error =
                getString(R.string.exchange_rate_invalid_amount)
            binding.exchangeRateConvertedAmount.text = getString(
                R.string.exchange_rate_amount_format,
                unavailable,
                toCurrency.code,
            )
            return
        }

        binding.exchangeRateAmountLayout.error = null
        val quote = currentQuote
        val converted = if (quote == null) {
            unavailable
        } else {
            convertedAmountFormat.format(amount.multiply(BigDecimal.valueOf(quote.unitRate)))
        }
        binding.exchangeRateConvertedAmount.text = getString(
            R.string.exchange_rate_amount_format,
            converted,
            toCurrency.code,
        )
    }

    private data class ExchangeCurrencyChoice(
        val code: String,
        val label: String,
    ) {
        override fun toString(): String = label
    }

    private data class SupportedCurrency(
        val code: String,
        @StringRes val nameRes: Int,
        val symbol: String,
    )

    companion object {
        private const val PREFERENCES_NAME = "exchange_rate_preferences"
        private const val KEY_FROM_CURRENCY = "from_currency"
        private const val KEY_TO_CURRENCY = "to_currency"
        private const val KEY_AMOUNT = "amount"
        private const val DEFAULT_FROM_CURRENCY = "CNY"
        private const val DEFAULT_TO_CURRENCY = "USD"
        private const val DEFAULT_AMOUNT = "100"

        private val SUPPORTED_CURRENCIES = listOf(
            SupportedCurrency("CNY", R.string.exchange_currency_cny, "CN¥"),
            SupportedCurrency("USD", R.string.exchange_currency_usd, "$"),
            SupportedCurrency("EUR", R.string.exchange_currency_eur, "€"),
            SupportedCurrency("JPY", R.string.exchange_currency_jpy, "¥"),
            SupportedCurrency("HKD", R.string.exchange_currency_hkd, "HK$"),
            SupportedCurrency("GBP", R.string.exchange_currency_gbp, "£"),
            SupportedCurrency("KRW", R.string.exchange_currency_krw, "₩"),
            SupportedCurrency("AUD", R.string.exchange_currency_aud, "A$"),
            SupportedCurrency("CAD", R.string.exchange_currency_cad, "C$"),
            SupportedCurrency("SGD", R.string.exchange_currency_sgd, "S$"),
            SupportedCurrency("CHF", R.string.exchange_currency_chf, "Fr"),
        )
    }
}
