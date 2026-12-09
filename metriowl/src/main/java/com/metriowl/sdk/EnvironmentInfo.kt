package com.metriowl.sdk

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import java.util.Locale

/** What the SDK knows about the device and the app; sent as `systemProps` with every event. */
internal data class EnvironmentInfo(
    var isDebug: Boolean = false,
    var osName: String = "",
    var osVersion: String = "",
    var locale: String = "",
    var appVersion: String = "",
    var appBuildNumber: String = "",
    var deviceModel: String = ""
) {
    companion object {
        @Suppress("DEPRECATION")
        fun get(context: Context): EnvironmentInfo {
            val isDebug = 0 != context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val appBuildNumber = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.longVersionCode.toString()
            } else {
                packageInfo.versionCode.toString()
            }

            return EnvironmentInfo(
                isDebug = isDebug,
                osName = "Android",
                osVersion = Build.VERSION.RELEASE ?: "",
                locale = Locale.getDefault().language,
                appVersion = packageInfo.versionName ?: "",
                appBuildNumber = appBuildNumber,
                deviceModel = Build.MODEL ?: ""
            )
        }
    }
}
