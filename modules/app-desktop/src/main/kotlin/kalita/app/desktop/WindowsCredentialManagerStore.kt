// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import com.sun.jna.FunctionMapper
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import kalita.platform.SecretStore

/**
 * Windows half of [SecretStore] (dev_plan.md NFR-8: "Windows Credential Manager") — jna-platform
 * (already in `libs.versions.toml` for the unrelated Tess4J/OCR use §13.1 pre-approved) declares
 * no `CredRead`/`CredWrite`/`CredDelete` bindings (checked the actual source, not assumed), so
 * this declares the `Advapi32` generic-credential functions directly — the standard, well-worn way
 * to reach this API from JNA; no narrower ready-made library exists for just this.
 *
 * Every credential is stored under `kalita/<key>` as `CRED_TYPE_GENERIC`, `CRED_PERSIST_LOCAL_MACHINE`
 * (survives reboots, stays on this machine) — distinct from anything a browser or another app
 * stores, by the `kalita/` prefix alone.
 */
internal object WindowsCredentialManagerStore : SecretStore {
    private const val TARGET_PREFIX = "kalita/"
    private const val CRED_TYPE_GENERIC = 1
    private const val CRED_PERSIST_LOCAL_MACHINE = 2

    @Structure.FieldOrder("dwLowDateTime", "dwHighDateTime")
    internal class FILETIME : Structure() {
        @JvmField var dwLowDateTime: Int = 0

        @JvmField var dwHighDateTime: Int = 0
    }

    @Structure.FieldOrder(
        "flags",
        "type",
        "targetName",
        "comment",
        "lastWritten",
        "credentialBlobSize",
        "credentialBlob",
        "persist",
        "attributeCount",
        "attributes",
        "targetAlias",
        "userName",
    )
    internal class CREDENTIAL(
        p: Pointer? = null,
    ) : Structure(p) {
        @JvmField var flags: Int = 0

        @JvmField var type: Int = 0

        @JvmField var targetName: WString? = null

        @JvmField var comment: WString? = null

        @JvmField var lastWritten: FILETIME = FILETIME()

        @JvmField var credentialBlobSize: Int = 0

        @JvmField var credentialBlob: Pointer? = null

        @JvmField var persist: Int = 0

        @JvmField var attributeCount: Int = 0

        @JvmField var attributes: Pointer? = null

        @JvmField var targetAlias: WString? = null

        @JvmField var userName: WString? = null
    }

    /**
     * CamelCase wrappers mapped via [WIN32_OPTIONS] to the Win32 wide entry points (`CredWriteW`,
     * `CredReadW`, `CredFree`, `CredDeleteW`) so Kotlin naming rules stay satisfied without suppressing.
     */
    private interface Advapi32Ext : StdCallLibrary {
        fun credWrite(
            credential: CREDENTIAL,
            flags: Int,
        ): Boolean

        fun credRead(
            targetName: WString,
            type: Int,
            flags: Int,
            credential: PointerByReference,
        ): Boolean

        fun credFree(buffer: Pointer)

        fun credDelete(
            targetName: WString,
            type: Int,
            flags: Int,
        ): Boolean
    }

    private val win32Options: Map<String, Any?> =
        HashMap(W32APIOptions.DEFAULT_OPTIONS).apply {
            put(
                Library.OPTION_FUNCTION_MAPPER,
                FunctionMapper { _, method ->
                    when (method.name) {
                        "credWrite" -> "CredWriteW"
                        "credRead" -> "CredReadW"
                        "credFree" -> "CredFree"
                        "credDelete" -> "CredDeleteW"
                        else -> method.name
                    }
                },
            )
        }

    private val lib: Advapi32Ext? =
        try {
            Native.load("Advapi32", Advapi32Ext::class.java, win32Options)
        } catch (_: UnsatisfiedLinkError) {
            null
        } catch (_: NoClassDefFoundError) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    override fun get(key: String): String? =
        withAdvapi { advapi ->
            val out = PointerByReference()
            var secret: String? = null
            if (advapi.credRead(WString(TARGET_PREFIX + key), CRED_TYPE_GENERIC, 0, out)) {
                val credPtr = out.value
                if (credPtr != null) {
                    try {
                        val cred = CREDENTIAL(credPtr)
                        cred.read()
                        secret =
                            cred.credentialBlob?.let {
                                String(it.getByteArray(0, cred.credentialBlobSize), Charsets.UTF_16LE)
                            }
                    } finally {
                        advapi.credFree(credPtr)
                    }
                }
            }
            secret
        }

    override fun put(
        key: String,
        value: String,
    ) {
        withAdvapi { advapi ->
            val blobBytes = value.toByteArray(Charsets.UTF_16LE)
            val blob = Memory(blobBytes.size.toLong().coerceAtLeast(1))
            blob.write(0, blobBytes, 0, blobBytes.size)
            val cred = CREDENTIAL()
            cred.type = CRED_TYPE_GENERIC
            cred.targetName = WString(TARGET_PREFIX + key)
            cred.credentialBlobSize = blobBytes.size
            cred.credentialBlob = blob
            cred.persist = CRED_PERSIST_LOCAL_MACHINE
            advapi.credWrite(cred, 0)
        }
    }

    override fun remove(key: String) {
        withAdvapi { advapi ->
            advapi.credDelete(WString(TARGET_PREFIX + key), CRED_TYPE_GENERIC, 0)
        }
    }

    private inline fun <T> withAdvapi(block: (Advapi32Ext) -> T): T? {
        val advapi = lib ?: return null
        return try {
            block(advapi)
        } catch (_: com.sun.jna.LastErrorException) {
            null
        } catch (_: IllegalStateException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: UnsatisfiedLinkError) {
            null
        }
    }
}
