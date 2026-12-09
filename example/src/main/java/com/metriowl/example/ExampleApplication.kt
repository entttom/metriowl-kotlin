package com.metriowl.example

import android.app.Application
import com.metriowl.sdk.InitOptions
import com.metriowl.sdk.MetriOwl
import com.metriowl.sdk.support.support
import org.json.JSONObject

/** Initializes the SDK once. The key and the host come from the build (a mock server on the development machine, no real server). */
class ExampleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        MetriOwl.instance.initialize(this, BuildConfig.METRIOWL_APP_KEY, InitOptions(host = BuildConfig.METRIOWL_HOST))
        MetriOwl.instance.trackEvent("app_started")
        // Optional: attach the app's own state to a report (only sent when the user agrees to diagnostics).
        MetriOwl.instance.support.setAppStateProvider { JSONObject().put("screen", "home").put("signed_in", true) }
    }
}
