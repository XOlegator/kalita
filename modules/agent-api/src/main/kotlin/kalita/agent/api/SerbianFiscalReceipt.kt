// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.i18n.I18n
import kalita.presentation.ReceiptStrings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URI
import java.time.OffsetDateTime
import javax.net.ssl.HttpsURLConnection

/** Failures deliberately contain neither the verification URL nor the server response. */
class FiscalVerificationException(
    message: String,
) : Exception(message)

/** Blocking transport seam. Implementations must not follow redirects or disclose the URL in errors. */
fun interface FiscalVerificationTransport {
    fun get(url: URI): ByteArray
}

private const val MAX_RESPONSE_BYTES = 1_048_576
private const val CONNECT_TIMEOUT_MS = 20_000
private const val READ_TIMEOUT_MS = 30_000
private const val HTTP_OK = 200
private const val HTTPS_PORT = 443
private const val COPY_BUFFER_SIZE = 8192
private const val MAX_FISCAL_URL_LENGTH = 8192
private const val MAX_AMOUNT_LENGTH = 32
private const val MAX_RECEIPT_ITEMS = 10_000

/** Default transport: HTTPS GET, no redirects, bounded response and finite timeouts. */
object HttpFiscalVerificationTransport : FiscalVerificationTransport {
    override fun get(url: URI): ByteArray {
        validateFiscalUrl(url)
        try {
            val connection = url.toURL().openConnection() as HttpsURLConnection
            return readFiscalResponse(connection)
        } catch (e: FiscalVerificationException) {
            throw e
        } catch (_: Exception) {
            throw FiscalVerificationException(ReceiptStrings.RECEIPT_FISCAL_UNREACHABLE)
        }
    }
}

internal fun readFiscalResponse(connection: HttpURLConnection): ByteArray {
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/json")
        if (connection.responseCode != HTTP_OK) {
            throw FiscalVerificationException(
                I18n.t("fiscal.http_error", "Verification service returned an HTTP error"),
            )
        }
        if (connection.contentLengthLong > MAX_RESPONSE_BYTES) {
            throw FiscalVerificationException(
                I18n.t("fiscal.too_large", "Verification response is too large"),
            )
        }
        return readBoundedBody(connection)
    } finally {
        connection.disconnect()
    }
}

private fun readBoundedBody(connection: HttpURLConnection): ByteArray =
    connection.inputStream.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_RESPONSE_BYTES) {
                throw FiscalVerificationException(
                    I18n.t("fiscal.too_large", "Verification response is too large"),
                )
            }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }

private fun validateFiscalUrl(uri: URI) {
    val validOrigin =
        uri.isAbsolute &&
            !uri.isOpaque &&
            uri.scheme.equals("https", true) &&
            uri.host.equals("suf.purs.gov.rs", true)
    val cleanAuthority =
        uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == HTTPS_PORT) &&
            uri.rawFragment == null &&
            uri.rawAuthority?.endsWith(":") != true
    if (!validOrigin || !cleanAuthority) {
        throw FiscalVerificationException(
            I18n.t("fiscal.invalid_url", "Invalid receipt verification URL"),
        )
    }
}

/**
 * Fetch a verified Serbian normal sale as review input. No proposal or operation is persisted.
 * Call off the UI thread; the caller chooses account, currency and categories during review.
 * Only the production Tax Administration host is accepted. The URL is never stored in the result.
 */
class SerbianFiscalReceiptClient(
    private val transport: FiscalVerificationTransport = HttpFiscalVerificationTransport,
) {
    fun verify(url: String): ReceiptProposalInput {
        val uri = parseAndValidateUrl(url)
        val bytes = fetchValidatedBytes(uri)
        return try {
            parseFiscalReceipt(bytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            throw FiscalVerificationException(
                I18n.t("fiscal.invalid_response", "Verification response is invalid or unsupported"),
            )
        }
    }

    private fun parseAndValidateUrl(url: String): URI =
        try {
            require(url.length <= MAX_FISCAL_URL_LENGTH) { "URL is too long" }
            URI(url).also(::validateFiscalUrl)
        } catch (_: Exception) {
            throw FiscalVerificationException(
                I18n.t("fiscal.invalid_url", "Invalid receipt verification URL"),
            )
        }

    private fun fetchValidatedBytes(uri: URI): ByteArray {
        val bytes =
            try {
                transport.get(uri)
            } catch (_: Exception) {
                throw FiscalVerificationException(
                    I18n.t("fiscal.fetch_failed", "Failed to get response from verification service"),
                )
            }
        if (bytes.size > MAX_RESPONSE_BYTES) {
            throw FiscalVerificationException(
                I18n.t("fiscal.too_large", "Verification response is too large"),
            )
        }
        return bytes
    }
}

private fun parseFiscalReceipt(text: String): ReceiptProposalInput {
    val root = Json.parseToJsonElement(text) as JsonObject
    require((root["isValid"] as? JsonPrimitive)?.let { !it.isString && it.booleanOrNull == true } == true)
    val request = root["invoiceRequest"] as JsonObject
    val result = root["invoiceResult"] as JsonObject

    fun zero(name: String): Boolean =
        (request[name] as? JsonPrimitive)?.let { !it.isString && it.content == "0" } == true
    require(zero("invoiceType") && zero("transactionType"))

    fun amount(value: Any?): BigDecimal {
        val p = value as JsonPrimitive
        require(!p.isString && p.content.length <= MAX_AMOUNT_LENGTH && p.content.matches(Regex("[0-9]+(\\.[0-9]+)?")))
        return BigDecimal(p.content).also { require(it.signum() > 0) }
    }
    val total = amount(result["totalAmount"])
    val items = request["items"] as JsonArray
    require(items.isNotEmpty() && items.size <= MAX_RECEIPT_ITEMS)
    val lines =
        items.map {
            val item = it as JsonObject
            val name = (item["name"] as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()
            ReceiptLine(
                name?.takeIf(String::isNotEmpty) ?: I18n.t("fiscal.item_fallback", "Receipt item"),
                amount(item["totalPrice"]),
                null,
            )
        }
    require(lines.fold(BigDecimal.ZERO) { sum, line -> sum + line.amount }.compareTo(total) == 0)
    val date =
        (result["sdcTime"] as? JsonPrimitive)
            ?.takeIf {
                it.isString
            }?.content
            ?.let { OffsetDateTime.parse(it).toLocalDate() }
    val merchant =
        (request["businessName"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.trim()
            ?.ifEmpty { null }
    return ReceiptProposalInput(merchant, date, null, null, total, null, null, lines)
}
