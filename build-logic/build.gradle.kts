// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

plugins {
    `kotlin-dsl`
}

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}

repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
}

// build-logic is its own Gradle build (pluginManagement.includeBuild), so it cannot share the
// root project's "libs" version catalog. Keep these two versions equal to kotlin / android-gradle-plugin
// in gradle/libs.versions.toml.
dependencies {
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    implementation("com.android.tools.build:gradle:9.5.1")
    // Compose compiler for app-android's UI (Этап 8 learning APK, ahead of the real Этап 10) —
    // keep equal to `kotlin` above and in gradle/libs.versions.toml; this plugin is versioned
    // in lockstep with the Kotlin compiler it instruments.
    implementation("org.jetbrains.kotlin.plugin.compose:org.jetbrains.kotlin.plugin.compose.gradle.plugin:2.4.21")
    // SBOM generation for release artifacts (dev_plan.md §13.4) — keep this version equal to
    // `cyclonedx` in gradle/libs.versions.toml.
    implementation("org.cyclonedx.bom:org.cyclonedx.bom.gradle.plugin:3.6.1")
    // Static analysis & style checking (dev_plan.md §13.3) — keep equal to gradle/libs.versions.toml.
    implementation("dev.detekt:detekt-gradle-plugin:2.0.0-alpha.7")
    implementation("org.jlleitschuh.gradle:ktlint-gradle:14.2.0")
    // PatchJackcessForAndroidTask (kalita.buildlogic): rewrites Jackcess's java.lang.System.Logger
    // usage, which doesn't exist on Android (see that task's own comment), to a local shim type.
    implementation("org.ow2.asm:asm:9.11.1")
    implementation("org.ow2.asm:asm-commons:9.11.1")

    // AGP's transitive deps run inside every Gradle build; raise known-vulnerable ones (catalog: build-floor-*).
    constraints {
        libs.bundles.build.tool.security.floors.get().forEach { implementation(it) { because("security floor for build tooling") } }
    }
}
