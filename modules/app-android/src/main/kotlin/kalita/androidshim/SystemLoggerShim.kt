// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.androidshim

import android.util.Log
import java.util.Locale
import java.util.function.Supplier

// Stand-ins for java.lang.System.Logger/Logger.Level, which Android's ART core library never
// implements (see PatchJackcessForAndroidTask, build-logic). Method/constant names mirror the
// real API exactly — the patch task only rewrites type references in Jackcess's bytecode, it
// does not rename methods, so the signatures here must match what Jackcess actually calls.
//
// Lives in the `main` source set (not androidTest): the patched jar's bytecode calls these classes
// from every runtime that carries it — the production APK included — and the plain-JVM unit tests
// inherit them through the main classes too. There android.jar is the mockable stub whose methods
// throw, so every Log call below is guarded: on a device it logs as usual, in a unit test the
// entry is silently dropped instead of failing DatabaseImpl's <clinit>.
enum class Level { ALL, TRACE, DEBUG, INFO, WARNING, ERROR, OFF }

interface Logger {
    fun isLoggable(level: Level): Boolean

    fun log(
        level: Level,
        msg: String?,
    )

    fun log(
        level: Level,
        msg: String?,
        thrown: Throwable?,
    )

    fun log(
        level: Level,
        msg: String?,
        vararg params: Any?,
    )

    fun log(
        level: Level,
        msgSupplier: Supplier<String>?,
    )

    fun log(
        level: Level,
        msgSupplier: Supplier<String>?,
        thrown: Throwable?,
    )
}

object SystemLoggerShim {
    /** Android log tags are limited to 23 characters — keep only the tail of Jackcess's logger name. */
    private const val MAX_TAG_LENGTH = 23

    @JvmStatic
    fun getLogger(name: String): Logger = AndroidLogger(name.takeLast(MAX_TAG_LENGTH))
}

private const val OFF_PRIORITY = Int.MAX_VALUE

private fun Level.toAndroidPriority(): Int =
    when (this) {
        Level.ALL, Level.TRACE -> Log.VERBOSE
        Level.DEBUG -> Log.DEBUG
        Level.INFO -> Log.INFO
        Level.WARNING -> Log.WARN
        Level.ERROR -> Log.ERROR
        Level.OFF -> OFF_PRIORITY
    }

/** `android.util.Log` on a device; `null` on a JVM unit test (android.jar's throwing stub). */
private inline fun <T> withLog(block: () -> T): T? = runCatching(block).getOrNull()

private class AndroidLogger(
    private val tag: String,
) : Logger {
    override fun isLoggable(level: Level): Boolean =
        level != Level.OFF && (withLog { Log.isLoggable(tag, level.toAndroidPriority()) } ?: false)

    override fun log(
        level: Level,
        msg: String?,
    ) {
        if (isLoggable(level)) withLog { Log.println(level.toAndroidPriority(), tag, msg ?: "null") }
    }

    override fun log(
        level: Level,
        msg: String?,
        thrown: Throwable?,
    ) {
        if (isLoggable(level)) {
            withLog { Log.println(level.toAndroidPriority(), tag, "$msg\n${Log.getStackTraceString(thrown)}") }
        }
    }

    override fun log(
        level: Level,
        msg: String?,
        vararg params: Any?,
    ) {
        if (isLoggable(level)) {
            withLog { Log.println(level.toAndroidPriority(), tag, String.format(Locale.US, msg ?: "null", *params)) }
        }
    }

    override fun log(
        level: Level,
        msgSupplier: Supplier<String>?,
    ) {
        if (isLoggable(level)) withLog { Log.println(level.toAndroidPriority(), tag, msgSupplier?.get() ?: "null") }
    }

    override fun log(
        level: Level,
        msgSupplier: Supplier<String>?,
        thrown: Throwable?,
    ) {
        if (isLoggable(level)) {
            withLog {
                Log.println(level.toAndroidPriority(), tag, "${msgSupplier?.get()}\n${Log.getStackTraceString(thrown)}")
            }
        }
    }
}
