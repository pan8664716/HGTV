// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.data

import android.content.Context
import android.net.Uri
import android.util.Log

/**
 * MediaStore Download 集合的删除兼容层。
 *
 * Android 11 的 MediaProvider 在处理该集合删除时，会同步通知
 * `DownloadManager.onMediaStoreDownloadsDeleted()`。部分电视固件没有注册
 * `downloads` provider，MediaProvider 会在系统进程内空指针崩溃，随后依赖它的
 * 应用进程也会被系统杀掉；调用方无法捕获这次跨进程崩溃，只能提前跳过删除。
 */
internal object MediaStoreDeleteCompat {
    private const val TAG = "HGTV-MEDIASTORE"
    private const val DOWNLOADS_AUTHORITY = "downloads"

    /**
     * 返回 true 表示删除已完成，或该固件缺少 downloads provider、已安全跳过；
     * 返回 false 只表示实际发起删除后失败。
     */
    fun delete(
        context: Context,
        uri: Uri,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Boolean {
        if (!hasDownloadsProvider(context)) {
            Log.w(TAG, "delete skipped: downloads provider unavailable uri=$uri")
            return true
        }
        return runCatching {
            context.contentResolver.delete(uri, selection, selectionArgs)
            true
        }.onFailure {
            Log.w(TAG, "MediaStore delete failed uri=$uri", it)
        }.getOrDefault(false)
    }

    private fun hasDownloadsProvider(context: Context): Boolean =
        runCatching {
            context.packageManager.resolveContentProvider(DOWNLOADS_AUTHORITY, 0) != null
        }.getOrDefault(false)
}
