package com.lumiere.animedrive.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.lumiere.animedrive.BuildConfig
import java.security.MessageDigest

data class AppDiagnosticInfo(
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val buildType: String,
    val runtimeSha1: String,
)

object AppDiagnostics {

    fun collect(context: Context): AppDiagnosticInfo {
        return AppDiagnosticInfo(
            packageName = context.packageName,
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            buildType = BuildConfig.BUILD_TYPE,
            runtimeSha1 = readRuntimeSha1(context),
        )
    }

    fun formatSha1Bytes(digest: ByteArray): String {
        return digest.joinToString(":") { byte -> "%02X".format(byte) }
    }

    @Suppress("DEPRECATION")
    private fun readRuntimeSha1(context: Context): String {
        return runCatching {
            val pm = context.packageManager
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES,
                )
                val signingInfo = info.signingInfo
                val sigs = if (signingInfo != null) {
                    if (signingInfo.hasMultipleSigners()) {
                        signingInfo.apkContentsSigners
                    } else {
                        signingInfo.signingCertificateHistory
                    }
                } else {
                    null
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNATURES,
                )
                info.signatures?.firstOrNull()?.toByteArray()
            }

            if (certBytes == null) {
                "Unavailable"
            } else {
                val md = MessageDigest.getInstance("SHA-1")
                formatSha1Bytes(md.digest(certBytes))
            }
        }.getOrElse { "Error: ${it.message}" }
    }
}
