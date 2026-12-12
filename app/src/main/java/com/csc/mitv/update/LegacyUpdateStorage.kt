package com.csc.mitv.update

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Android 6 only: its installer reads the downloaded APK from external storage, which needs the
 * storage permissions granted at run time. Every later Android hands the installer a content URI,
 * and file:// reaches apps' own external directories without them, so nothing is asked there.
 */
internal object LegacyUpdateStorage {
    private const val REQUEST_STORAGE = 2101
    private val permissions = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )

    fun needsPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.M ||
            permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        ) return false
        val cache = context.externalCacheDir ?: return true
        val directory = File(cache, "updates")
        return !(directory.isDirectory || directory.mkdirs()) || !directory.canWrite()
    }

    fun requestPermission(context: Context) {
        var current = context
        while (current is ContextWrapper) {
            if (current is Activity) {
                ActivityCompat.requestPermissions(current, permissions, REQUEST_STORAGE)
                return
            }
            val base = current.baseContext
            if (base === current) break
            current = base
        }
        Log.w("AerialUpdates", "no activity to request legacy update storage permission")
    }
}