package com.example.data.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val GOOGLE_APP_ID_RES = "google_app_id"
private const val DEFAULT_WEB_CLIENT_ID_RES = "default_web_client_id"

data class FirebaseRuntimeStatus(
    val isFirebaseConfigured: Boolean,
    val isAppCheckInstalled: Boolean,
    val hasWebClientId: Boolean,
    val statusDetail: String
)

object FirebaseAvailability {
    @Volatile
    var status: FirebaseRuntimeStatus = FirebaseRuntimeStatus(
        isFirebaseConfigured = false,
        isAppCheckInstalled = false,
        hasWebClientId = false,
        statusDetail = "Initializing runtime..."
    )
        private set

    fun update(newStatus: FirebaseRuntimeStatus) {
        status = newStatus
    }

    fun isFirebaseReady(context: Context): Boolean {
        return try {
            FirebaseApp.getApps(context).isNotEmpty()
        } catch (_: Throwable) {
            false
        }
    }

    fun readGeneratedStringSafely(context: Context, resourceName: String): String? {
        val resId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        if (resId == 0) return null
        return runCatching { context.getString(resId) }.getOrNull()?.takeIf { it.isNotBlank() }
    }
}

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        // Safely check if google-services.json generated google_app_id or FirebaseApp already exists.
        // Prevents crashes on GitHub builds where google-services.json is intentionally omitted.
        val googleAppId = FirebaseAvailability.readGeneratedStringSafely(context, GOOGLE_APP_ID_RES)
        val hasWebClientId = FirebaseAvailability.readGeneratedStringSafely(context, DEFAULT_WEB_CLIENT_ID_RES) != null

        if (FirebaseApp.getApps(context).isEmpty()) {
            if (googleAppId != null) {
                FirebaseApp.initializeApp(context)
            } else {
                Log.w(TAG, "google-services.json not present in build; running in local/custom-backend mode.")
                FirebaseAvailability.update(
                    FirebaseRuntimeStatus(
                        isFirebaseConfigured = false,
                        isAppCheckInstalled = false,
                        hasWebClientId = hasWebClientId,
                        statusDetail = "Local / Custom Server Mode (google-services.json absent)"
                    )
                )
                return
            }
        }

        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseAvailability.update(
                FirebaseRuntimeStatus(
                    isFirebaseConfigured = false,
                    isAppCheckInstalled = false,
                    hasWebClientId = hasWebClientId,
                    statusDetail = "FirebaseApp unavailable in this build"
                )
            )
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit() is required before installing DebugAppCheckProviderFactory
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret configured successfully.")
            } else {
                Log.w(TAG, "No debug token found in Intent extra.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            FirebaseAvailability.update(
                FirebaseRuntimeStatus(
                    isFirebaseConfigured = true,
                    isAppCheckInstalled = true,
                    hasWebClientId = hasWebClientId,
                    statusDetail = "Firebase AI Logic + Debug App Check Active"
                )
            )
        } else {
            val siteKey = FirebaseAvailability.readGeneratedStringSafely(context, RECAPTCHA_SITE_KEY_RES)
            if (!siteKey.isNullOrBlank()) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                FirebaseAvailability.update(
                    FirebaseRuntimeStatus(
                        isFirebaseConfigured = true,
                        isAppCheckInstalled = true,
                        hasWebClientId = hasWebClientId,
                        statusDetail = "Firebase AI Logic + reCAPTCHA Enterprise Active"
                    )
                )
            } else {
                Log.e(TAG, "recaptcha_site_key string resource not found or blank.")
                FirebaseAvailability.update(
                    FirebaseRuntimeStatus(
                        isFirebaseConfigured = true,
                        isAppCheckInstalled = false,
                        hasWebClientId = hasWebClientId,
                        statusDetail = "Firebase active (recaptcha_site_key missing in release)"
                    )
                )
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
        FirebaseAvailability.update(
            FirebaseRuntimeStatus(
                isFirebaseConfigured = FirebaseAvailability.isFirebaseReady(context),
                isAppCheckInstalled = false,
                hasWebClientId = false,
                statusDetail = "App Check init error: ${e.localizedMessage ?: "unknown"}"
            )
        )
    }
}
