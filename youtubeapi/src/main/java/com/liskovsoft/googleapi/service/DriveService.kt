package com.liskovsoft.googleapi.service

import android.net.Uri
import com.liskovsoft.googleapi.drive3.DriveServiceInt
import com.liskovsoft.sharedutils.rx.RxHelper
import io.reactivex.Observable
import java.io.File
import java.io.InputStream

object DriveService {
    @JvmStatic
    fun uploadFile(file: File, path: Uri): Observable<Void> {
        return RxHelper.fromRunnable { DriveServiceInt.uploadFile(file, path) }
    }

    @JvmStatic
    fun uploadFile(content: String, path: Uri): Observable<Void> {
        return RxHelper.fromRunnable { DriveServiceInt.uploadFile(content, path) }
    }

    /**
     * A new file of its own type (e.g. a screenshot, "image/png") in the folders of the path: emits its ID (see
     * DriveServiceInt.uploadNewFile)
     */
    @JvmStatic
    fun uploadNewFile(file: File, path: Uri, mimeType: String): Observable<String> {
        return RxHelper.fromCallable { DriveServiceInt.uploadNewFile(file, path, mimeType) }
    }

    @JvmStatic
    fun getFile(path: Uri): Observable<InputStream?> {
        return RxHelper.fromCallable { DriveServiceInt.getFile(path) }
    }

    @JvmStatic
    fun getFileList(path: Uri): Observable<List<String?>?> {
        return RxHelper.fromCallable { DriveServiceInt.getFileList(path) }
    }

    @JvmStatic
    fun getFolderList(path: Uri): Observable<List<String?>?> {
        return RxHelper.fromCallable { DriveServiceInt.getFolderList(path) }
    }
}