// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.OperationKind
import kalita.i18n.I18n
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.util.Base64

/** Which wire format the vision model speaks. */
enum class VisionProvider(
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
) {
    /** Anthropic Messages API (Claude). */
    Anthropic("Claude (Anthropic)", "https://api.anthropic.com", "claude-sonnet-5-5"),

    /**
     * OpenAI-style `/chat/completions` with image parts —
     * OpenAI, OpenRouter, Together, a self-hosted vLLM/Ollama, …
     */
    OpenAiCompatible("OpenAI-compatible API", "https://api.openai.com/v1", "gpt-4o"),
}

data class RecognizerConfig(
    val provider: VisionProvider,
    val baseUrl: String,
    val model: String,
    val apiKey: String,
) {
    val ready: Boolean get() = apiKey.isNotBlank() && model.isNotBlank() && baseUrl.isNotBlank()
}

/** One photographed part of a receipt, already scaled down for upload. */
class ReceiptImage(
    val bytes: ByteArray,
    val mimeType: String = "image/jpeg",
)

/** Recognition failed in a way worth showing to the person as text (network, key, unreadable photo, bad answer). */
class RecognitionException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** One blocking HTTPS POST; a seam so the recogniser is testable without a network. Throws [RecognitionException]. */
fun interface VisionTransport {
    fun post(
        url: String,
        headers: Map<String, String>,
        body: String,
    ): String
}

object HttpVisionTransport : VisionTransport {
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 180_000
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
    private const val MAX_ERROR_SNIPPET = 300

    override fun post(
        url: String,
        headers: Map<String, String>,
        body: String,
    ): String {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection)
        return try {
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body.toByteArray()) }
            readResponseText(conn)
        } catch (e: IOException) {
            throw RecognitionException(
                I18n.t(
                    "recognition.no_connection",
                    "Cannot connect to recognition service: {reason}",
                    mapOf("reason" to (e.message ?: e.javaClass.simpleName)),
                ),
                e,
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun readResponseText(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val stream = if (code in HTTP_OK_MIN..HTTP_OK_MAX) conn.inputStream else conn.errorStream
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        if (code !in HTTP_OK_MIN..HTTP_OK_MAX) {
            throw RecognitionException(
                I18n.t(
                    "recognition.http_error",
                    "Recognition service returned error {code}: {reason}",
                    mapOf("code" to code, "reason" to errorText(text)),
                ),
            )
        }
        return text
    }

    private fun errorText(body: String): String =
        runCatching {
            val o = Json.parseToJsonElement(body).jsonObject
            (o["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
                ?: o["error"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: body.take(MAX_ERROR_SNIPPET)
}

data class RecognitionTarget(
    val dataset: Dataset,
    val dataDirectory: java.io.File,
    val device: String,
    val now: Instant = Instant.now(),
)

/**
 * Receipt photos → a pending [ReceiptProposal] (dev_plan.md §12.19, §12.1): the phone has no agent of its
 * own and the chat apps (Claude, DeepSeek) offer no way to hand them pictures and take a structured
 * answer back, so Kalita asks a vision model's API directly. What it gets back is validated against the
 * open database (unknown ids dropped), corrected by what earlier receipts taught ([ReceiptLearningStore]),
 * and stored as an ordinary proposal — the same review window and the same «nothing is written until the
 * person confirms» rule as for an agent on the computer. [publish] receives the fully prepared proposal
 * and controls its storage; by default it is written immediately, as in the original contract.
 */
class ReceiptRecognizer(
    private val transport: VisionTransport = HttpVisionTransport,
    private val publish: (
        ReceiptProposalStore,
        ReceiptProposal,
    ) -> ReceiptProposal = { store, proposal -> store.add(proposal) },
) {
    fun recognize(
        images: List<ReceiptImage>,
        config: RecognizerConfig,
        target: RecognitionTarget,
    ): ReceiptProposal {
        if (images.isEmpty()) {
            throw RecognitionException(I18n.t("recognition.no_images", "No receipt images provided"))
        }
        if (!config.ready) {
            throw RecognitionException(
                I18n.t(
                    "recognition.not_configured",
                    "Recognition is not configured: URL, model, and API key are required",
                ),
            )
        }
        val request = buildRequest(config, images, target.dataset)
        val reply = transport.post(request.url, request.headers, request.body)
        return store(parseReply(config.provider, reply, target.dataset), target, preserveSelections = false)
    }

    /**
     * The no-key path: the person ran [ReceiptPrompt.manual] in a chat app they already pay for and pasted
     * the model's answer. Same validation and learning as [recognize]; the answer is only text, so the
     * same «nothing is written before the review» rule holds.
     */
    fun importReply(
        text: String,
        dataset: Dataset,
        dataDirectory: java.io.File,
        device: String,
        now: Instant = Instant.now(),
    ): ReceiptProposal =
        store(parseModelJson(text, dataset), RecognitionTarget(dataset, dataDirectory, device, now), false)

    fun importInput(
        input: ReceiptProposalInput,
        dataset: Dataset,
        dataDirectory: java.io.File,
        device: String,
        now: Instant = Instant.now(),
    ): ReceiptProposal = store(input, RecognitionTarget(dataset, dataDirectory, device, now), preserveSelections = true)

    private fun store(
        input: ReceiptProposalInput,
        target: RecognitionTarget,
        preserveSelections: Boolean,
    ): ReceiptProposal {
        val store = ReceiptProposalStore(target.dataDirectory)
        val lines = applyLearning(input, target.dataset, target.dataDirectory, preserveSelections)
        return publish(
            store,
            ReceiptProposal(
                id = store.newId(),
                createdAt = target.now,
                device = target.device,
                clientRequestId = "recognize-${store.newId()}",
                merchant = input.merchant?.trim()?.ifEmpty { null },
                date = input.date,
                currencyId = input.currencyId,
                accountFromId = input.accountFromId,
                total = input.total,
                note = input.note,
                imagePath = null,
                lines = lines,
                status = RECEIPT_STATUS_PENDING,
                resolution = null,
            ),
        )
    }

    class Request(
        val url: String,
        val headers: Map<String, String>,
        val body: String,
    )

    internal fun buildRequest(
        config: RecognizerConfig,
        images: List<ReceiptImage>,
        dataset: Dataset,
    ): Request {
        val system = ReceiptPrompt.system(dataset)
        val task = ReceiptPrompt.task(images.size)
        val base = config.baseUrl.trimEnd('/')
        return when (config.provider) {
            VisionProvider.Anthropic -> buildAnthropicRequest(config, base, system, task, images)
            VisionProvider.OpenAiCompatible -> buildOpenAiRequest(config, base, system, task, images)
        }
    }

    /** The model's text out of a provider response, then the validated proposal input out of that text. */
    internal fun parseReply(
        provider: VisionProvider,
        responseBody: String,
        dataset: Dataset,
    ): ReceiptProposalInput {
        val text =
            try {
                extractProviderText(provider, responseBody)
            } catch (e: SerializationException) {
                throwUnexpectedReply(e)
            } catch (e: IllegalArgumentException) {
                throwUnexpectedReply(e)
            } catch (e: IllegalStateException) {
                throwUnexpectedReply(e)
            } catch (e: NoSuchElementException) {
                throwUnexpectedReply(e)
            }
        return parseModelJson(text, dataset)
    }

    internal fun parseModelJson(
        text: String,
        dataset: Dataset,
    ): ReceiptProposalInput {
        val o = extractModelJsonObject(text)
        o["error"]
            ?.jsonPrimitive
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?.let {
                throw RecognitionException(
                    I18n.t("recognition.failed", "Receipt not recognized: {reason}", mapOf("reason" to it)),
                )
            }
        val lines =
            (o["lines"] as? JsonArray).orEmpty().mapNotNull { el ->
                val l = el as? JsonObject ?: return@mapNotNull null
                val label =
                    l["text"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.trim()
                        .orEmpty()
                val amount =
                    l["amount"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.let(::decimal)
                        ?.takeIf { it.signum() > 0 }
                        ?: return@mapNotNull null
                if (label.isEmpty()) return@mapNotNull null
                val item =
                    l["budgetItemId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.takeIf {
                        dataset.budgetItem(it)?.deleted == false
                    }
                ReceiptLine(label, amount, item)
            }
        if (lines.isEmpty()) {
            throw RecognitionException(I18n.t("recognition.no_lines", "No receipt items found in the images"))
        }

        fun id(name: String) = o[name]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
        return ReceiptProposalInput(
            merchant = o["merchant"]?.jsonPrimitive?.contentOrNull,
            date =
                o["date"]?.jsonPrimitive?.contentOrNull?.let {
                    runCatching { java.time.LocalDate.parse(it.trim().take(ISO_DATE_LENGTH)) }.getOrNull()
                },
            currencyId = id("currencyId")?.takeIf { dataset.currency(it)?.deleted == false },
            accountFromId = id("accountFromId")?.takeIf { dataset.account(it)?.deleted == false },
            total = o["total"]?.jsonPrimitive?.contentOrNull?.let(::decimal),
            note = o["note"]?.jsonPrimitive?.contentOrNull,
            imagePath = null,
            lines = lines,
        )
    }

    private fun decimal(s: String): BigDecimal? =
        s
            .trim()
            .replace(" ", "")
            .replace(',', '.')
            .toBigDecimalOrNull()

    /** What earlier receipts taught beats a fresh guess when it is confident (same rule as `get_receipt_hints`). */
    private fun applyLearning(
        input: ReceiptProposalInput,
        dataset: Dataset,
        dataDirectory: java.io.File,
        preserveSelections: Boolean,
    ): List<ReceiptLine> {
        val hints = categorizationHints(input.lines.map { it.text }, input.merchant, dataset, dataDirectory)
        val byText = hints.filter { it.confidence >= HINT_CONFIDENCE }.associateBy { it.text }
        val settings = ReceiptCategorizationStore(dataDirectory)
        return input.lines.map { l ->
            val hint = byText[l.text]
            val model = l.budgetItemId?.takeIf { dataset.budgetItem(it)?.deleted == false }
            val item =
                if (preserveSelections && model != null) {
                    model
                } else if (hint?.basis == "dictionary") {
                    model ?: hint.budgetItemId
                } else {
                    hint?.budgetItemId ?: model ?: settings.dictionaryHint(l.text, dataset)
                }
            l.copy(budgetItemId = item)
        }
    }

    private companion object {
        const val HINT_CONFIDENCE = 0.7
        const val ISO_DATE_LENGTH = 10
    }
}

private const val ANTHROPIC_MAX_TOKENS = 8192
private const val MODEL_REPLY_SNIPPET = 200

private fun throwUnexpectedReply(cause: Throwable): Nothing =
    throw RecognitionException(
        I18n.t("recognition.unexpected_reply", "Unexpected response from recognition service"),
        cause,
    )

private fun throwUnreadableModelJson(cause: Throwable): Nothing =
    throw RecognitionException(
        I18n.t("recognition.unparseable_reply", "Could not parse model reply as receipt data"),
        cause,
    )

private fun buildAnthropicRequest(
    config: RecognizerConfig,
    base: String,
    system: String,
    task: String,
    images: List<ReceiptImage>,
): ReceiptRecognizer.Request {
    val content =
        buildUserContent(images, task) { img ->
            buildJsonObject {
                put("type", "image")
                put(
                    "source",
                    buildJsonObject {
                        put("type", "base64")
                        put("media_type", img.mimeType)
                        put("data", Base64.getEncoder().encodeToString(img.bytes))
                    },
                )
            }
        }
    return ReceiptRecognizer.Request(
        url = if (base.endsWith("/v1")) "$base/messages" else "$base/v1/messages",
        headers = mapOf("x-api-key" to config.apiKey, "anthropic-version" to "2023-06-01"),
        body =
            buildJsonObject {
                put("model", config.model)
                put("max_tokens", ANTHROPIC_MAX_TOKENS)
                put("system", system)
                put(
                    "messages",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put("content", content)
                            },
                        )
                    },
                )
            }.toString(),
    )
}

private fun buildOpenAiRequest(
    config: RecognizerConfig,
    base: String,
    system: String,
    task: String,
    images: List<ReceiptImage>,
): ReceiptRecognizer.Request {
    val content =
        buildUserContent(images, task) { img ->
            buildJsonObject {
                put("type", "image_url")
                put(
                    "image_url",
                    buildJsonObject {
                        put("url", "data:${img.mimeType};base64," + Base64.getEncoder().encodeToString(img.bytes))
                    },
                )
            }
        }
    return ReceiptRecognizer.Request(
        url = "$base/chat/completions",
        headers = mapOf("Authorization" to "Bearer ${config.apiKey}"),
        body =
            buildJsonObject {
                put("model", config.model)
                put("temperature", 0)
                put(
                    "messages",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "system")
                                put("content", system)
                            },
                        )
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put("content", content)
                            },
                        )
                    },
                )
            }.toString(),
    )
}

private fun buildUserContent(
    images: List<ReceiptImage>,
    task: String,
    encodeImage: (ReceiptImage) -> JsonObject,
): JsonArray =
    buildJsonArray {
        images.forEachIndexed { i, img ->
            add(
                buildJsonObject {
                    put("type", "text")
                    put(
                        "text",
                        I18n.t(
                            "recognition.frame_label",
                            "Photo {index} of {total}:",
                            mapOf("index" to (i + 1), "total" to images.size),
                        ),
                    )
                },
            )
            add(encodeImage(img))
        }
        add(
            buildJsonObject {
                put("type", "text")
                put("text", task)
            },
        )
    }

private fun extractProviderText(
    provider: VisionProvider,
    responseBody: String,
): String {
    val root = Json.parseToJsonElement(responseBody).jsonObject
    return when (provider) {
        VisionProvider.Anthropic ->
            root
                .getValue("content")
                .jsonArray
                .filter { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "text" }
                .joinToString("\n") {
                    it.jsonObject
                        .getValue("text")
                        .jsonPrimitive.content
                }
        VisionProvider.OpenAiCompatible ->
            root
                .getValue("choices")
                .jsonArray
                .first()
                .jsonObject
                .getValue("message")
                .jsonObject
                .getValue("content")
                .let { c ->
                    if (c is JsonArray) {
                        c.joinToString("") {
                            it.jsonObject["text"]
                                ?.jsonPrimitive
                                ?.contentOrNull
                                .orEmpty()
                        }
                    } else {
                        c.jsonPrimitive.content
                    }
                }
    }
}

private fun extractModelJsonObject(text: String): JsonObject {
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end <= start) {
        throw RecognitionException(
            I18n.t(
                "recognition.no_receipt_data",
                "Model did not return receipt data: {snippet}",
                mapOf("snippet" to text.take(MODEL_REPLY_SNIPPET)),
            ),
        )
    }
    return try {
        Json.parseToJsonElement(text.substring(start, end + 1)).jsonObject
    } catch (e: SerializationException) {
        throwUnreadableModelJson(e)
    } catch (e: IllegalArgumentException) {
        throwUnreadableModelJson(e)
    }
}

/** The instructions the vision model gets — the whole contract between Kalita and the model lives here. */
object ReceiptPrompt {
    fun system(dataset: Dataset): String =
        buildString {
            appendLine("You parse receipt photos for the personal finance app Kalita.")
            appendLine("Return ONLY a single JSON object, without explanation or markdown:")
            appendLine(
                """{"merchant": "store name or null", "date": "YYYY-MM-DD or null", """ +
                    """"currencyId": number or null, "accountFromId": number or null, """ +
                    """"total": "receipt total, e.g. 1234.50, or null", "note": "short note or null", """ +
                    """"lines": [{"text": "item name as printed on receipt", """ +
                    """"amount": "line total amount, e.g. 199.99", "budgetItemId": number or null}]}""",
            )
            appendLine("""If the receipt cannot be read, return {"error": "reason"}.""")
            appendLine()
            appendLine("Rules:")
            appendLine(
                "- All images are parts of the SAME receipt, ordered top to bottom. " +
                    "Regions may overlap: do not duplicate items from overlapping areas.",
            )
            appendLine(
                "- One `lines` entry per purchased item. `amount` is the final line total " +
                    "(quantity × price), positive number with dot decimal separator. " +
                    "Subtract line-level discounts from that line; do not invent an overall receipt discount.",
            )
            appendLine(
                "- Do not include taxes (VAT), payment method, change, loyalty points, or subtotal lines in `lines`. " +
                    "`total` is the payable total printed on the receipt.",
            )
            appendLine("- Keep `text` in the receipt language (clean up noise if needed); `date` is the receipt date.")
            appendLine(
                "- Pick `budgetItemId` ONLY from the category list below, choosing the most specific " +
                    "(leaf over parent when available); null if unsure. " +
                    "`currencyId` and `accountFromId` must come only from the lists below, else null.",
            )
            appendLine()
            appendLine("Expense categories (id — path):")
            for (item in expenseItems(dataset)) appendLine("${item.first} — ${item.second}")
            appendLine()
            appendLine("Currencies (id — name):")
            for (c in dataset.currencies.filter { !it.deleted }) appendLine("${c.id} — ${c.name}")
            appendLine()
            appendLine("Accounts (id — name):")
            for (a in dataset.accounts.filter { !it.deleted }) appendLine("${a.id} — ${a.name}")
        }

    /** One self-contained message for a chat app: the contract, then the task (the photos are attached by hand). */
    fun manual(
        dataset: Dataset,
        imageCount: Int,
    ): String = system(dataset) + "\n" + task(imageCount)

    fun task(imageCount: Int): String =
        if (imageCount == 1) {
            "Parse this receipt image and return JSON matching the schema above."
        } else {
            "Parse these $imageCount images as parts of one receipt and return JSON matching the schema above."
        }

    private fun expenseItems(dataset: Dataset): List<Pair<Long, String>> {
        val rootId =
            dataset.operationTypes
                .firstOrNull { !it.deleted && it.kind == OperationKind.Expense }
                ?.budgetRootId
        return dataset.budgetItems
            .filter { !it.deleted && isInBudgetBranch(dataset, it.id, rootId) && it.id != rootId }
            .mapNotNull { item -> budgetPath(dataset, item.id)?.let { item.id to it } }
            .sortedBy { it.second }
    }
}
