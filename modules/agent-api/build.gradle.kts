// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

plugins {
    id("kalita.kotlin-core")
    id("kalita.quality")
}

dependencies {
    api(project(":modules:presentation"))
    api(project(":plugins:reconcile"))
    api(project(":modules:sync"))
    api(project(":modules:platform"))
    implementation(project(":modules:storage-local"))
    implementation(project(":modules:storage-mdb"))
    implementation(libs.kotlinx.serialization.json)
}
