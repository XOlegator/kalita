// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Non-secret coordinates of a Nextcloud-backed database cache directory (`nextcloud-location.json`).
 * Stored alongside `sync-state.json` so CLI/MCP tools and desktop/mobile helpers can find the
 * server URL, login name, and remote `Data.mdb` path from the cache directory alone (never the
 * password — that remains in OS [kalita.platform.SecretStore]).
 */
data class NextcloudLocationInfo(
    val server: String,
    val loginName: String,
    val remotePath: String,
)

object NextcloudLocationInfoStore {
    private const val FILE_NAME = "nextcloud-location.json"

    fun read(dataDirectory: File): NextcloudLocationInfo? {
        val file = File(dataDirectory, FILE_NAME)
        if (!file.isFile) return null
        return try {
            val obj = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            val server = obj["server"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val login = obj["loginName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val remotePath = obj["remotePath"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            if (server != null && login != null && remotePath != null) {
                NextcloudLocationInfo(server, login, remotePath)
            } else {
                null
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun write(
        dataDirectory: File,
        info: NextcloudLocationInfo,
    ) {
        dataDirectory.mkdirs()
        val target = File(dataDirectory, FILE_NAME)
        val tmp = File(dataDirectory, "$FILE_NAME.tmp")
        val json =
            buildJsonObject {
                put("server", info.server)
                put("loginName", info.loginName)
                put("remotePath", info.remotePath)
            }.toString()
        tmp.writeText(json, Charsets.UTF_8)
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
