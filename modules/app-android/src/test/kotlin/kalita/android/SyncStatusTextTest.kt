// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kalita.i18n.I18n
import kalita.presentation.KalitaTranslations
import kalita.storage.api.SyncStatus
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class SyncStatusTextTest {
    @BeforeEach
    fun forceEnglish() {
        KalitaTranslations.ensureBuiltInsLoaded()
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun resetLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @Test
    fun `databases that never sync show no status line`() {
        syncStatusText(null) shouldBe null
        syncStatusText(SyncStatus.Local) shouldBe null
        syncStatusText(SyncStatus.ReadOnly("busy")) shouldBe null
    }

    @Test
    fun `nextcloud states are told in words, with the queue size declined`() {
        syncStatusText(SyncStatus.Synced) shouldBe "Everything synced"
        syncStatusText(SyncStatus.Pending(1)) shouldBe "Pending upload: 1 change"
        syncStatusText(SyncStatus.Pending(3)) shouldBe "Pending upload: 3 changes"
        syncStatusText(SyncStatus.Offline("x"))!! shouldContain "Offline"
        syncStatusText(SyncStatus.Conflicted(emptyList()))!! shouldContain "Conflict"

        I18n.setLanguage("ru")
        syncStatusText(SyncStatus.Synced) shouldBe "Всё отправлено"
        syncStatusText(SyncStatus.Pending(1)) shouldBe "Ждёт отправки: 1 изменение"
        syncStatusText(SyncStatus.Pending(3)) shouldBe "Ждёт отправки: 3 изменения"
        syncStatusText(SyncStatus.Pending(5)) shouldBe "Ждёт отправки: 5 изменений"
        syncStatusText(SyncStatus.Pending(11)) shouldBe "Ждёт отправки: 11 изменений"
        syncStatusText(SyncStatus.Pending(21)) shouldBe "Ждёт отправки: 21 изменение"
        syncStatusText(SyncStatus.Offline("x"))!! shouldContain "Нет связи"
        syncStatusText(SyncStatus.Conflicted(emptyList()))!! shouldContain "Конфликт"

        I18n.setLanguage("sr")
        syncStatusText(SyncStatus.Pending(1)) shouldBe "Чека слање: 1 измена"
        syncStatusText(SyncStatus.Pending(3)) shouldBe "Чека слање: 3 измене"
        syncStatusText(SyncStatus.Pending(5)) shouldBe "Чека слање: 5 измена"
    }
}
