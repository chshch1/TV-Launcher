package com.csc.mitv.wallpaper

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/**
 * Frame reading for the owner's own videos, in this process (FilmKeyFrame) rather than through the
 * media server's retriever, which needs the hardware decoder the paused wallpaper player still
 * holds (Hisense VIDAA_TV MTK9652, issue #1251).
 */
internal object VideoFrames {
    /**
     * The key frame of [file] nearest [atMs], at [w]×[h], read and decoded in this process, one at a
     * time. [key] names the file in the decoder's little index.
     */
    suspend fun keyFrameOfFile(file: java.io.File, key: String, atMs: Long, w: Int, h: Int): FilmKeyFrame.Frame =
        runInterruptible(keyFrames) {
            // Behind whatever else wants the CPU: Home coming back beside it waited 1.7-2.1 s for
            // its picture instead of 1.0 (Xiaomi MiTV-MFTR0). Given back after: the thread is one of
            // Dispatchers.IO's.
            val tid = android.os.Process.myTid()
            val before = android.os.Process.getThreadPriority(tid)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                FilmKeyFrame.decode(
                    androidx.media3.datasource.FileDataSource.Factory(),
                    android.net.Uri.fromFile(file), "video:$key", atMs, w, h,
                )
            } finally {
                android.os.Process.setThreadPriority(before)
            }
        }

    private val keyFrames = Dispatchers.IO.limitedParallelism(1)
}