package com.liskovsoft.googleapi.drive3

import android.net.Uri
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.googleapi.drive3.data.FileMetadata
import com.liskovsoft.googleapi.oauth2.impl.GoogleSignInService
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.InputStream
import java.util.concurrent.Callable

internal object DriveServiceInt {
    private const val FILE_MIME_TYPE = "text/plain"
    private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
    private val mDriveApi = RetrofitHelper.create(DriveApi::class.java)
    /**
     * Not with the object: getUserEmail runs while the sign-in service is made (see OAuth2AccountManager#moveSharedSignIns)
     */
    private val mSignInService by lazy { GoogleSignInService.instance() }

    @JvmStatic
    fun uploadFile(file: File, path: Uri): Unit = withAuth {
        uploadFile(file.asRequestBody(FILE_MIME_TYPE.toMediaTypeOrNull()), path)
    }

    @JvmStatic
    fun uploadFile(content: String, path: Uri): Unit = withAuth {
        uploadFile(content.toRequestBody(FILE_MIME_TYPE.toMediaTypeOrNull()), path)
    }

    private fun uploadFile(file: RequestBody, path: Uri) {
        val segments = path.pathSegments
        var metadata: FileMetadata? = null

        segments.forEachIndexed { idx, name ->
            val thisMetadata = findMetadata(name, metadata?.id)

            metadata = if (idx == segments.lastIndex) {
                createOrUpdateFile(name, file, thisMetadata?.id, metadata?.id)
            } else {
                createOrUpdateFolder(name, thisMetadata?.id, metadata?.id)
            }

            if (metadata == null) {
                metadata = thisMetadata
            }
        }
    }

    /**
     * A new file of its own type (e.g. a screenshot, "image/png", which Drive then shows as a picture, not as text), in the folders of
     * the path. A folder missing is made; one the user deleted (in the trash) isn't filled again, a new one is made. A failed request
     * throws why, with the host, e.g. "HTTP 403 (www.googleapis.com)".
     *
     * @return the new file's ID
     */
    @JvmStatic
    fun uploadNewFile(file: File, path: Uri, mimeType: String): String = withAuth {
        val segments = path.pathSegments
        require(segments.isNotEmpty()) { "No file name in the path" }
        var parentId: String? = null

        for (folderName in segments.subList(0, segments.lastIndex)) {
            val folder = findFolder(folderName, parentId) ?: RetrofitHelper.getWithErrorsStrict(mDriveApi.createFolder(
                FileMetadata(name = folderName, mimeType = FOLDER_MIME_TYPE, parents = parentId?.let { listOf(it) })))
            parentId = folder?.id ?: throw IllegalStateException(RetrofitHelper.takeNoAnswerReason())
        }

        val metadata = FileMetadata(name = segments.last(), mimeType = mimeType, parents = parentId?.let { listOf(it) })
        val created = RetrofitHelper.getWithErrorsStrict(mDriveApi.uploadFile(metadata, file.asRequestBody(mimeType.toMediaTypeOrNull())))

        created?.id ?: throw IllegalStateException(RetrofitHelper.takeNoAnswerReason())
    }

    /**
     * The email of the Google account of a Drive sign-in, made with its authorization (not the selected account's): which account it
     * is, which Drive's own scope (drive.file) tells (2026-12-18)
     * @param authorization e.g. "Bearer ya29..."
     * @return null when Drive's answer has none
     * @throws IllegalStateException without an answer, why with the host, e.g. "HTTP 401 (www.googleapis.com)"
     */
    @JvmStatic
    fun getUserEmail(authorization: String): String? {
        val about = RetrofitOkHttpHelper.callWithAuthHeaders(mapOf("Authorization" to authorization), Callable {
            RetrofitHelper.getWithErrorsStrict(mDriveApi.getAbout())
        }) ?: throw IllegalStateException(RetrofitHelper.takeNoAnswerReason())

        return about.user?.emailAddress
    }

    /**
     * The requests of the call go with the Drive sign-in of the account in use (see GoogleSignInService#getAuthHeaders), on this thread
     * only: never with the TV sign-in's, which YouTube's requests on the other threads go with meanwhile, nor with another account's
     * @throws IllegalStateException without a Drive sign-in, or when its authorization can't be made
     */
    private fun <T> withAuth(call: () -> T): T {
        val headers = mSignInService.getAuthHeaders() ?: return call()

        return RetrofitOkHttpHelper.callWithAuthHeaders(headers, Callable { call() })
    }

    /**
     * Not in the trash
     */
    private fun findFolder(name: String, parentId: String?): FileMetadata? {
        val query = "name = '${escapeQuery(name)}' and mimeType = '$FOLDER_MIME_TYPE' and trashed = false" +
                (parentId?.let { " and parents in '$it'" } ?: "")

        return RetrofitHelper.get(mDriveApi.getList(query))?.files?.firstOrNull()
    }

    /**
     * A value in a query's quotes: https://developers.google.com/drive/api/guides/ref-search-terms
     */
    private fun escapeQuery(value: String): String {
        return value.replace("\\", "\\\\").replace("'", "\\'")
    }

    @JvmStatic
    fun getFile(path: Uri): InputStream? = withAuth {
        findFileId(path)?.let { fileId -> RetrofitHelper.get(mDriveApi.getFile(fileId))?.byteStream() }
    }

    @JvmStatic
    fun getFileList(path: Uri): List<String?>? {
        return getList(path, FILE_MIME_TYPE)
    }

    @JvmStatic
    fun getFolderList(path: Uri): List<String?>? {
        return getList(path, FOLDER_MIME_TYPE)
    }

    private fun getList(path: Uri, mimeType: String): List<String?>? = withAuth {
        findFileId(path)?.let { folderId ->
            // List folder contents
            val folderContentsQuery = "mimeType='$mimeType' and parents in '$folderId'"

            RetrofitHelper.get(mDriveApi.getList(folderContentsQuery))?.files?.mapNotNull { it?.name }
        }
    }

    private fun createOrUpdateFolder(folderName: String, folderId: String?, parentFolderId: String?): FileMetadata? {
        return if (folderId == null) {
            createFolder(folderName, parentFolderId)
        } else null // already exists
    }

    private fun createFolder(folderName: String, parentFolderId: String?): FileMetadata? {
        val metadata = FileMetadata(name = folderName,
            mimeType = DriveApiHelper.GOOGLE_FOLDER_MIME_TYPE, parents = parentFolderId?.let { listOf(parentFolderId) })
        return RetrofitHelper.get(mDriveApi.createFolder(metadata))
    }

    private fun createOrUpdateFile(fileName: String, file: RequestBody, fileId: String?, parentFolderId: String?): FileMetadata? {
        return if (fileId == null) {
            createFile(fileName, file, parentFolderId)
        } else {
            updateFile(file, fileId)
        }
    }

    private fun createFile(fileName: String, file: RequestBody, parentFolderId: String?): FileMetadata? {
        val metadata = FileMetadata(name = fileName, mimeType = FILE_MIME_TYPE, parents = parentFolderId?.let { listOf(parentFolderId) })
        return RetrofitHelper.get(mDriveApi.uploadFile(metadata, file))
    }

    private fun updateFile(file: RequestBody, fileId: String?): FileMetadata? {
        return fileId?.let { RetrofitHelper.get(mDriveApi.updateFile(fileId, file)) }
    }

    private fun findFileId(path: Uri): String? {
        val segments = path.pathSegments
        var metadata: FileMetadata? = null

        segments.forEachIndexed { idx, name ->
            metadata = findMetadata(name, metadata?.id)

            if (idx == segments.lastIndex) {
                return metadata?.id
            }
        }

        return null
    }

    private fun findMetadata(name: String, parentId: String?): FileMetadata? {
        val fileQuery = if (parentId == null) "name = '${name}'" else "name = '${name}' and parents in '${parentId}'"
        val result = RetrofitHelper.get(mDriveApi.getList(fileQuery))
        return result?.files?.firstOrNull()
    }
}