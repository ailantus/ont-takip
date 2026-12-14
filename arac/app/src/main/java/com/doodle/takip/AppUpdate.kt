package com.doodle.takip

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** GitHub Releases üzerinden otomatik güncelleme denetimi (ONT ARAÇ). */
object AppUpdate {
    const val VERSION_URL = "https://raw.githubusercontent.com/ailantus/ont-takip/main/arac-version.txt"

    fun currentVersionCode(ctx: Context): Int = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    } catch (_: Exception) {
        0
    }

    /** arac-version.txt: 1. satır versionCode, 2. satır versionName. Başarısızsa null. */
    suspend fun fetchRemote(): Pair<Int, String>? = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(VERSION_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "ONT-ARAC-Android")
            }
            if (conn.responseCode !in 200..299) return@withContext null
            val text = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val code = lines.getOrNull(0)?.toIntOrNull() ?: return@withContext null
            val name = lines.getOrNull(1) ?: return@withContext null
            Pair(code, name)
        } catch (_: Exception) {
            null
        }
    }

    /** APK'yı GitHub sürümünden indirir; ilerlemeyi 0..1 olarak bildirir. */
    suspend fun downloadApk(ctx: Context, versionName: String, onProgress: (Float) -> Unit): File? = withContext(Dispatchers.IO) {
        try {
            val url = "https://github.com/ailantus/ont-takip/releases/download/arac-v$versionName/ONT-ARAC.apk"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ONT-ARAC-Android")
            }
            if (conn.responseCode !in 200..299) return@withContext null
            val total = conn.contentLengthLong.coerceAtLeast(1L)
            val outFile = File(ctx.cacheDir, "ONT-ARAC-update.apk")
            conn.inputStream.use { input ->
                outFile.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        read += n
                        onProgress((read.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            conn.disconnect()
            if (outFile.length() > 100_000) outFile else null
        } catch (_: Exception) {
            null
        }
    }

    /** İzin yoksa bilinmeyen kaynaklar ayarını açar (false döner); kurulum hazırsa başlatır (true). */
    fun install(ctx: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            } catch (_: Exception) {
            }
            return false
        }
        return try {
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
