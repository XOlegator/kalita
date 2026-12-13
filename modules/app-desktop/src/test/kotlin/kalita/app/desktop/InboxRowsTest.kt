// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import kalita.i18n.I18n
import kalita.presentation.KalitaTranslations
import kalita.presentation.Strings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.util.Locale

class InboxRowsTest {
    @BeforeEach
    fun pinSourceLanguage() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun restoreLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @Test
    fun `agent preview preserves identifiers and displays optional fields`() {
        val result =
            Json
                .parseToJsonElement(
                    """{"entries":[{"id":"draft-1","createdAt":"2026-01-01T00:00:00Z","device":"agent:test",""" +
                        """"clientRequestId":"req-1","preview":{"date":"2026-01-02","amount":"10.00",""" +
                        """"currency":"RUB","operationType":"Expense","budgetItem":"Food",""" +
                        """"counterparty":null,"accountFrom":"Card","accountTo":null,"comment":"Lunch"}}]}""",
                ).jsonObject
        agentInboxRows(result, Locale.US, ZoneId.of("America/New_York")) shouldBe
            listOf(
                listOf(
                    "12/31/25, 7:00:00\u202fPM",
                    "1/2/26",
                    "10.00",
                    "RUB",
                    "Expense",
                    "Food",
                    "",
                    "Card",
                    "",
                    "Lunch",
                    "",
                    "agent:test",
                    "req-1",
                    "draft-1",
                ),
            )
    }

    @Test
    fun `a draft that looks like a journal purchase names the rows in its own column`() {
        val result =
            Json
                .parseToJsonElement(
                    """{"entries":[{"id":"draft-1","createdAt":"2026-01-01T00:00:00Z","device":"agent:test",""" +
                        """"clientRequestId":"req-1","preview":{"date":"2026-01-02","amount":"10.00"},""" +
                        """"possibleDuplicates":[{"id":12,"date":"2026-01-02",""" +
                        """"amount":"10.00","comment":"Lunch"}]},""" +
                        """{"id":"draft-2","createdAt":"2026-01-01T00:00:00Z","device":"agent:test",""" +
                        """"clientRequestId":"req-2","preview":{"date":"2026-01-02","amount":"10.00"},""" +
                        """"possibleDuplicates":[{"id":13,"date":"2026-01-02","amount":"4.00",""" +
                        """"comment":null},{"id":14,"date":"2026-01-02","amount":"6.00","comment":null}]}]}""",
                ).jsonObject
        val rows = agentInboxRows(result, Locale.US, ZoneId.of("UTC"))
        agentHeaders.indexOf(Strings.INBOX_POSSIBLE_DUPLICATES) shouldBe 10
        rows.map { it[10] } shouldBe listOf("#12 02.01.2026 · 10.00", "#13 + #14 02.01.2026 · 10.00")
        // The rest of the row is untouched by the new column.
        rows[0].takeLast(3) shouldBe listOf("agent:test", "req-1", "draft-1")
        rows[0].dropLast(3).takeLast(1) shouldBe listOf("#12 02.01.2026 · 10.00")
    }

    @Test
    fun `a draft whose whole receipt is already in the journal says so in its column`() {
        val result =
            Json
                .parseToJsonElement(
                    """{"entries":[{"id":"draft-1","device":"agent:test","clientRequestId":"req-1",""" +
                        """"preview":{"date":"2026-01-02","amount":"10.00"},"possibleDuplicates":[""" +
                        """{"id":13,"date":"2026-01-02","amount":"4.00"},""" +
                        """{"id":14,"date":"2026-01-02","amount":"16.00"}],"wholeReceipt":true},""" +
                        """{"id":"draft-2","device":"agent:test","clientRequestId":"req-1",""" +
                        """"preview":{"date":"2026-01-02","amount":"10.00"},"possibleDuplicates":[""" +
                        """{"id":13,"date":"2026-01-02","amount":"4.00"},""" +
                        """{"id":14,"date":"2026-01-02","amount":"16.00"}],"wholeReceipt":false}]}""",
                ).jsonObject
        val rows = agentInboxRows(result, Locale.US, ZoneId.of("UTC"))
        rows.map { it[10] } shouldBe
            listOf(
                "${Strings.INBOX_WHOLE_RECEIPT}: #13 + #14 02.01.2026 · 20.00",
                "#13 + #14 02.01.2026 · 20.00",
            )
    }

    @Test
    fun `invalid and missing dates remain visible without breaking the inbox`() {
        val result =
            Json
                .parseToJsonElement(
                    """{"entries":[{"id":"id","createdAt":"invalid","device":"agent","clientRequestId":"req",""" +
                        """"preview":{"date":"bad-date"}},{"id":"id2","preview":{}}]}""",
                ).jsonObject
        val rows = agentInboxRows(result, Locale.US, ZoneId.of("UTC"))
        rows[0].take(2) shouldBe listOf("invalid", "bad-date")
        rows[1].take(2) shouldBe listOf("", "")
    }

    @Test
    fun `empty inbox has no rows`() {
        agentInboxRows(Json.parseToJsonElement("""{"entries":[]}""").jsonObject) shouldBe emptyList()
    }

    @Test
    fun `russian language uses numeric dd MM yyyy format regardless of host format locale`() {
        KalitaTranslations.ensureInitialized()
        I18n.setLanguage("ru")
        val result =
            Json
                .parseToJsonElement(
                    """{"entries":[{"id":"draft-ru","createdAt":"2026-12-13T20:53:46Z","device":"agent:test",""" +
                        """"clientRequestId":"req-ru","preview":{"date":"2026-11-29","amount":"500.00"}}]}""",
                ).jsonObject
        val row = agentInboxRows(result, zone = ZoneId.of("UTC")).single()
        row[INBOX_COL_CREATED] shouldBe "13.12.2026, 20:53:46"
        row[INBOX_COL_DATE] shouldBe "29.11.2026"
    }
}
