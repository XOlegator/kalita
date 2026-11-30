// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

/**
 * The version of this build, as `kalita --version` prints it. Every shipped form of the `kalita`
 * launcher is a jpackage image (the installed package, the AppImage/`.tar.gz`, the `.mcpb` server),
 * and jpackage hands its `--app-version` to the app as this system property. Run from a class
 * directory instead, there is nothing to read — the same "dev" the desktop's «О программе» falls
 * back to.
 */
object KalitaVersion {
    fun current(): String = System.getProperty("jpackage.app-version")?.trim()?.takeIf { it.isNotEmpty() } ?: "dev"
}
