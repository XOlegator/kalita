// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.i18n.I18n
import kalita.presentation.KalitaTranslations
import kalita.presentation.LanguageStrings
import kalita.presentation.Strings
import java.io.File
import java.nio.charset.StandardCharsets

private const val LANGUAGE_FILE_NAME = "language.txt"

/** Triggers Compose recomposition of active screens whenever [I18n.state] revision changes. */
internal val LocalTranslationRevision = staticCompositionLocalOf { 0L }

/** Stores the user's selected language tag (`"system"` or built-in BCP-47 code) inside `filesDir`. */
internal class AndroidLanguageStore(
    private val filesDir: File,
) {
    private val file: File = File(filesDir, LANGUAGE_FILE_NAME)

    fun exists(): Boolean = file.isFile

    fun readChoice(): String =
        if (file.isFile) {
            file.readText(StandardCharsets.UTF_8).trim().ifEmpty { I18n.SYSTEM_LANGUAGE }
        } else {
            I18n.SYSTEM_LANGUAGE
        }

    fun writeChoice(choice: String) {
        filesDir.mkdirs()
        val normalized = choice.trim().ifEmpty { I18n.SYSTEM_LANGUAGE }
        file.writeText(normalized, StandardCharsets.UTF_8)
    }
}

/** Loads built-in `.po` translations and applies the saved Android language preference. */
internal fun initAndroidLocalization(filesDir: File) {
    KalitaTranslations.ensureInitialized()
    val store = AndroidLanguageStore(filesDir)
    if (store.exists() || I18n.configuredChoice == I18n.SYSTEM_LANGUAGE) {
        I18n.setLanguage(store.readChoice())
    }
}

@Composable
internal fun AndroidLanguageDialog(
    selectedChoice: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val builtIns = I18n.availableLanguages().filter { it.builtIn }
    val sysCode = I18n.resolvedSystemLanguageCode
    val sysName = builtIns.firstOrNull { it.code == sysCode }?.nativeName ?: sysCode
    val entries =
        listOf(I18n.SYSTEM_LANGUAGE to LanguageStrings.systemResolved(sysName)) +
            builtIns.map { it.code to it.nativeName }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(LanguageStrings.DIALOG_TITLE) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                for ((code, label) in entries) {
                    val selected = code.equals(selectedChoice, ignoreCase = true)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(code) }
                                .padding(vertical = 4.dp),
                    ) {
                        RadioButton(selected = selected, onClick = { onSelect(code) })
                        Text(label, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(Strings.CLOSE) } },
    )
}
