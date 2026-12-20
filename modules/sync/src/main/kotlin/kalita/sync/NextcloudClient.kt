// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** One WebDAV entry from [NextcloudClient.list] — a file or folder under the probed path. */
data class NextcloudEntry(
    val path: String,
    val isFolder: Boolean,
    val etag: String?,
    val size: Long?,
)

/** Metadata-only probe result (§10.2's `PROPFIND` poll) — no body downloaded. */
data class NextcloudFileInfo(
    val etag: String,
    val size: Long,
)

/** A downloaded file: bytes plus the ETag/checksum the server returned alongside them. */
data class NextcloudFile(
    val bytes: ByteArray,
    val etag: String,
    val sha1: String?,
)

sealed interface NextcloudPutResult {
    /** Uploaded; [etag] is the new version's ETag, straight from the PUT response — no extra round trip. */
    data class Applied(
        val etag: String,
    ) : NextcloudPutResult

    /** `If-Match`/`If-None-Match` was not satisfied — someone else changed (or already created) the file first. */
    data class PreconditionFailed(
        val currentEtag: String?,
    ) : NextcloudPutResult

    data class Failed(
        val code: Int,
        val message: String,
    ) : NextcloudPutResult
}

class NextcloudHttpException(
    val code: Int,
    message: String,
) : IOException("HTTP $code: $message")

/**
 * Plain WebDAV client for one Nextcloud account (dev_plan.md §10.1/§10.2): `PROPFIND` to poll an
 * ETag without downloading, `GET` to download, `PUT` with `If-Match`/`If-None-Match` for the
 * optimistic-concurrency write, plus `MOVE` and `DELETE` for cloud receipt management.
 */
class NextcloudClient(
    server: String,
    private val loginName: String,
    appPassword: String,
    private val http: OkHttpClient = defaultHttpClient(),
) {
    private val davBase = "${server.trimEnd('/')}/remote.php/dav/files/$loginName"
    private val auth = Credentials.basic(loginName, appPassword)

    private fun request(path: String) =
        Request.Builder().url(davBase + NextcloudDavXml.normalizePath(path)).header("Authorization", auth)

    /** `PROPFIND Depth: 0` — just the ETag/size, for the §10.2 polling loop. `null` if the path doesn't exist. */
    fun stat(path: String): NextcloudFileInfo? {
        val req = request(path).method("PROPFIND", PROPFIND_BASIC_BODY).header("Depth", "0").build()
        return http.newCall(req).execute().use { resp ->
            when (resp.code) {
                HTTP_NOT_FOUND -> null
                HTTP_MULTI_STATUS -> NextcloudDavXml.parseStatInfo(resp.body.string())
                else -> throw NextcloudHttpException(resp.code, resp.body.string())
            }
        }
    }

    /** Downloads the file. `null` if it doesn't exist. */
    fun get(path: String): NextcloudFile? {
        val req = request(path).get().build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == HTTP_NOT_FOUND) return null
            if (!resp.isSuccessful) throw NextcloudHttpException(resp.code, resp.body.string())
            val etag =
                resp.header("ETag")?.let(NextcloudDavXml::unquote)
                    ?: throw NextcloudHttpException(resp.code, "no ETag in GET response")
            val checksum = resp.header("OC-Checksum")?.substringAfter("SHA1:", "")?.ifEmpty { null }
            return NextcloudFile(resp.body.bytes(), etag, checksum)
        }
    }

    /** `PUT` with `If-Match: <ifMatchEtag>` (§10.2's rebase step, the one normal write path). */
    fun put(
        path: String,
        bytes: ByteArray,
        ifMatchEtag: String,
    ): NextcloudPutResult =
        executePut(
            request(path).put(bytes.toRequestBody(OCTET_STREAM)).header("If-Match", NextcloudDavXml.quote(ifMatchEtag)),
        )

    /** `PUT` with `If-None-Match: *` — the very first upload only (FR-S1 "Переместить базу в Nextcloud"). */
    fun putIfAbsent(
        path: String,
        bytes: ByteArray,
    ): NextcloudPutResult =
        executePut(request(path).put(bytes.toRequestBody(OCTET_STREAM)).header("If-None-Match", "*"))

    private fun executePut(builder: Request.Builder): NextcloudPutResult {
        http.newCall(builder.build()).execute().use { resp ->
            return when {
                resp.code == HTTP_PRECONDITION_FAILED ->
                    NextcloudPutResult.PreconditionFailed(resp.header("ETag")?.let(NextcloudDavXml::unquote))
                resp.isSuccessful ->
                    NextcloudPutResult.Applied(
                        resp.header("ETag")?.let(NextcloudDavXml::unquote)
                            ?: throw NextcloudHttpException(resp.code, "no ETag in PUT response"),
                    )
                else -> NextcloudPutResult.Failed(resp.code, resp.body.string())
            }
        }
    }

    /** `MKCOL` — creates a folder on the server. Succeeds if created (`201`) or already exists (`405`). */
    fun mkcol(folderPath: String) {
        val trimmed = folderPath.trim('/')
        if (trimmed.isEmpty()) return
        val req = request(trimmed).method("MKCOL", EMPTY_BODY).build()
        http.newCall(req).execute().use { resp ->
            if (resp.code != HTTP_CREATED && resp.code != HTTP_METHOD_NOT_ALLOWED) {
                throw NextcloudHttpException(resp.code, resp.body.string())
            }
        }
    }

    /** Creates every missing segment along [folderPath] using WebDAV `MKCOL`. */
    fun ensureFolder(folderPath: String) {
        val segments = folderPath.trim('/').split('/').filter { it.isNotEmpty() }
        val acc = StringBuilder()
        for (segment in segments) {
            if (acc.isNotEmpty()) acc.append('/')
            acc.append(segment)
            mkcol(acc.toString())
        }
    }

    /** `PROPFIND Depth: 1` — the folder's immediate children, for a file picker (FR-S1/FR-S2). */
    fun list(folderPath: String): List<NextcloudEntry> {
        val req = request(folderPath).method("PROPFIND", PROPFIND_BASIC_BODY).header("Depth", "1").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw NextcloudHttpException(resp.code, resp.body.string())
            return NextcloudDavXml.parseListResponse(resp.body.string(), folderPath, loginName)
        }
    }

    /**
     * WebDAV `MOVE` from [fromPath] to [toPath]. Returns `true` on `201`/`204`, `false` when the
     * source is missing (`404`) or destination already exists with `overwrite = false` (`412`).
     */
    fun move(
        fromPath: String,
        toPath: String,
        overwrite: Boolean = false,
    ): Boolean {
        val destination = davBase + NextcloudDavXml.encodeDavPath(NextcloudDavXml.normalizePath(toPath))
        val req =
            request(fromPath)
                .method("MOVE", EMPTY_BODY)
                .header("Destination", destination)
                .header("Overwrite", if (overwrite) "T" else "F")
                .build()
        http.newCall(req).execute().use { resp ->
            return when (resp.code) {
                HTTP_CREATED, HTTP_NO_CONTENT -> true
                HTTP_NOT_FOUND, HTTP_PRECONDITION_FAILED -> false
                else -> throw NextcloudHttpException(resp.code, resp.body.string())
            }
        }
    }

    /** WebDAV `DELETE` on a file or folder. Returns `true` if deleted (`200`/`204`), `false` if absent (`404`). */
    fun delete(path: String): Boolean {
        val req = request(path).delete().build()
        http.newCall(req).execute().use { resp ->
            return when (resp.code) {
                HTTP_OK, HTTP_NO_CONTENT -> true
                HTTP_NOT_FOUND -> false
                else -> throw NextcloudHttpException(resp.code, resp.body.string())
            }
        }
    }

    companion object {
        private const val HTTP_OK = 200
        private const val HTTP_CREATED = 201
        private const val HTTP_NO_CONTENT = 204
        private const val HTTP_MULTI_STATUS = 207
        internal const val HTTP_NOT_FOUND = 404
        private const val HTTP_METHOD_NOT_ALLOWED = 405
        private const val HTTP_PRECONDITION_FAILED = 412
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)
        private val XML_MEDIA_TYPE = "application/xml".toMediaType()
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
        private val PROPFIND_BASIC_BODY =
            (
                """<?xml version="1.0"?>""" +
                    """<d:propfind xmlns:d="DAV:"><d:prop>""" +
                    """<d:getetag/><d:getcontentlength/><d:resourcetype/>""" +
                    """</d:prop></d:propfind>"""
            ).toRequestBody(XML_MEDIA_TYPE)
    }
}

/** `PROPFIND Depth: 1` — the folder's immediate children, or empty list if the folder does not exist (`404`). */
fun NextcloudClient.listOrEmpty(folderPath: String): List<NextcloudEntry> =
    try {
        list(folderPath)
    } catch (e: NextcloudHttpException) {
        if (e.code == NextcloudClient.HTTP_NOT_FOUND) emptyList() else throw e
    }
