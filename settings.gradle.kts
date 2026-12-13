// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

import org.gradle.api.initialization.resolve.RepositoriesMode

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    // gradle/libs.versions.toml is auto-detected as the "libs" catalog; declaring it again here
    // via versionCatalogs { from(files(...)) } makes Gradle 9.8.1 load it twice and fail with
    // "Multiple 'from' invocations" (confirmed by bisecting against a minimal repro).
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "kalita"

// Domain and infrastructure (dev_plan.md §9.2) — filled in across stages 1, 2, 7a and 9.
include(
    ":modules:core",
    ":modules:i18n",
    ":modules:storage-api",
    ":modules:storage-mdb",
    ":modules:storage-local",
    ":modules:sync",
    ":modules:presentation",
    ":modules:plugin-api",
    ":modules:plugin-host",
    ":modules:platform",
    ":modules:app-android",
    ":modules:agent-api",
    ":modules:app-cli",
    ":modules:app-server",
    ":modules:cli",
)

// Bank-side and built-in plugins (dev_plan.md §9.2 `plugins/`): pure Kotlin on top of plugin-api,
// shared by both shells.
include(
    ":plugins:reconcile",
    ":plugins:backup",
    ":plugins:import-apibank",
    ":plugins:import-statement",
    ":plugins:rates-cbr",
)

// -Pfdroid (dev_plan.md's own settings.gradle.kts tree, §9.2): app-desktop pulls QtJambi, whose
// native artifacts F-Droid's from-source build cannot accept (§8.3) — excluded from the project
// graph entirely for that build, not just left unbuilt, so resolving it is never even attempted.
if (!providers.gradleProperty("fdroid").isPresent) {
    include(":modules:app-desktop")
}
