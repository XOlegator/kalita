<!--
SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
SPDX-License-Identifier: GPL-3.0-only
-->

# Translating Kalita

Kalita's source language is **English** (`en`). All user interface strings across the Desktop app, Android app, CLI, and plugins use standard **GNU Gettext** catalogs (`.pot` / `.po`).

Built-in languages currently shipped with Kalita:

- `en` — English (source)
- `ru` — Russian (`Русский`)
- `sr` — Serbian Cyrillic (`Српски (ћирилица)`)
- `sr-Latn` — Serbian Latin (`Srpski (latinica)`)

You do **not** need programming tools or a compiler to translate Kalita or test your translation on the Desktop.

## Quick Start for Translators (Poedit, No Coding Required)

1. **Get the template file (`kalita.pot`)**:
   - Either open Kalita on Desktop, go to **View → Language… → Save template (.pot)…**, and save `kalita.pot`.
   - Or download [`modules/presentation/src/main/resources/i18n/kalita.pot`](../modules/presentation/src/main/resources/i18n/kalita.pot) directly from the repository.
2. **Open it in [Poedit](https://poedit.net/)** (free, works on Linux, Windows, and macOS):
   - Choose **Create New Translation…** (or open `kalita.pot` and click **Create new translation**).
   - Select your target language.
   - Translate each entry shown in Poedit. Entries with singular/plural variants show separate tabs (`Singular`, `Plural`, or 3+ forms depending on your language).
   - Save the file as `<code>.po` (for example `fr.po`, `de.po`, `es.po`).
3. **Test it directly inside Kalita (single file)**:
   - Open Kalita Desktop → **View → Language…**.
   - Click **Install from file…** and pick your `.po` file.
   - If the file lacks a `Language` header, Kalita will ask for the language code (e.g. `fr`) and optional display name once.
   - Confirm switching the interface to inspect your translation live!

Kalita copies the `.po` file into your user configuration folder automatically (`~/.config/kalita/translations/` on Linux, `%APPDATA%\kalita\translations\` on Windows) and checks it for syntax errors. You can update the translation by installing an updated `.po` file, or delete a custom translation with **Remove** in the same dialog.

> **Android note:** The Android app bundles all built-in languages inside the APK (no external file installation) — switch built-in languages via **Menu (⋮) → Language…** or **Language…** on the welcome screen. Community translations merged into the repository appear in Android builds automatically on the next release.

## `.po` File Format & Headers

If you edit a `.po` file with any UTF-8 text editor instead of Poedit, ensure these header fields inside the first `msgid ""` / `msgstr ""` block are set accurately:

```po
# SPDX-FileCopyrightText: 2026 Your Name <you@example.com>
# SPDX-License-Identifier: GPL-3.0-only
msgid ""
msgstr ""
"Project-Id-Version: Kalita 1.0\n"
"Language: fr\n"
"X-Language-Name: Français\n"
"MIME-Version: 1.0\n"
"Content-Type: text/plain; charset=UTF-8\n"
"Content-Transfer-Encoding: 8bit\n"
"Plural-Forms: nplurals=2; plural=(n > 1);\n"
```

- `Language`: BCP-47 tag (`fr`, `de`, `es`, `uk`, `pt-BR`, `sr-Latn`, etc.).
- `X-Language-Name` *(optional, recommended)*: Native language name shown in Kalita's **Language…** dialog.
- `Plural-Forms`: Standard GNU Gettext plural header expression (supports standard `n`, `%`, `==`, `!=`, `<`, `<=`, `>`, `>=`, `&&`, `||`, `?:`).

## Rules When Translating Strings

- **Keep `{placeholders}` verbatim:** Do **not** translate variable names inside braces such as `{count}`, `{date}`, `{name}`, `{reason}`, `{percent}`. Reordering placeholders in a sentence is fine; deleting or renaming them will fail validation.
- **Keep `msgctxt` untouched:** Context identifiers (e.g. `msgctxt "journal.title"`) match runtime code keys — never translate or change them.
- **Preserve `&` menu mnemonics:** Where the English source starts with or includes an `&` mnemonic (such as `&File`, `&Open…`), place `&` before a memorable letter in your translation (e.g. `&Datei`, `&Öffnen…`). Note that ` & ` with spaces around it (e.g. `Receipt rules & dictionary…`) is simply an ampersand character, not a mnemonic.
- **Preserve Qt file filter separators (`;;`):** Filters like `Microsoft Access (*.mdb);;All files (*)` must keep `;;` and `(*...)` globs intact: translate only the human-readable description (`Microsoft Access (*.mdb);;Alle Dateien (*)`).
- **Preserve leading/trailing spacing fragments:** A few composition fragments include intentional leading/trailing spaces or punctuation (for example `" · from account "` or `", already linked earlier: {count}"`) so compound lines format cleanly.
- **Database contents stay untouched:** Names stored inside `Data.mdb` (account names, category trees, counterparties, currencies) come from the user's own file and are never altered by UI translation.

## Contributing a Built-In Translation

1. Add your completed `<code>.po` file under `modules/presentation/src/main/resources/i18n/<code>.po` with REUSE SPDX headers:
   ```po
   # SPDX-FileCopyrightText: 2026 <Your Name> <your@email>
   # SPDX-License-Identifier: GPL-3.0-only
   ```
2. Register the new built-in language in `KalitaTranslations.builtInSpecs` (`modules/presentation/src/main/kotlin/kalita/presentation/KalitaMessages.kt`).
3. Verify your translation compiles cleanly and passes placeholder, completeness, and licensing checks:
   ```bash
   ./gradlew :modules:i18n:check :modules:presentation:check
   reuse lint
   ```
4. Open a Pull Request following [CONTRIBUTING.md](../CONTRIBUTING.md) (`feat(i18n): add <language> translation`, written in English).
