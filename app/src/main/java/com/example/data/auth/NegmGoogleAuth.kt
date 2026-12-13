package com.example.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.data.ai.FirebaseAvailability
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val TAG = "NegmGoogleAuth"

data class OwnerAuthState(
    val isSignedIn: Boolean = false,
    val uid: String = "",
    val displayName: String = "",
    val email: String = "",
    val isGoogleAuthAvailable: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

object NegmGoogleAuthHelper {
    fun currentOwnerState(context: Context): OwnerAuthState {
        val ready = FirebaseAvailability.isFirebaseReady(context)
        val hasClientId = FirebaseAvailability.readGeneratedStringSafely(context, "default_web_client_id") != null
        if (!ready) {
            return OwnerAuthState(
                isSignedIn = false,
                isGoogleAuthAvailable = false
            )
        }
        val user = runCatching { Firebase.auth.currentUser }.getOrNull()
        return OwnerAuthState(
            isSignedIn = user != null,
            uid = user?.uid.orEmpty(),
            displayName = user?.displayName.orEmpty().ifBlank { "NEGM Owner" },
            email = user?.email.orEmpty(),
            isGoogleAuthAvailable = hasClientId
        )
    }

    fun attemptAutoSignIn(
        context: Context,
        scope: CoroutineScope,
        onResult: (OwnerAuthState) -> Unit
    ) {
        if (!FirebaseAvailability.isFirebaseReady(context)) {
            onResult(currentOwnerState(context))
            return
        }
        if (Firebase.auth.currentUser != null) {
            onResult(currentOwnerState(context))
            return
        }
        val activity = context.findActivity() ?: run {
            onResult(currentOwnerState(context))
            return
        }
        val clientId = FirebaseAvailability.readGeneratedStringSafely(context, "default_web_client_id")
            ?: run {
                onResult(currentOwnerState(context))
                return
            }

        val credentialManager = CredentialManager.create(context)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Silent auto sign-in skipped: ${e.message}")
            } finally {
                onResult(currentOwnerState(context))
            }
        }
    }

    fun signInWithGoogle(
        context: Context,
        scope: CoroutineScope,
        onLoading: (Boolean) -> Unit,
        onSuccess: (OwnerAuthState) -> Unit,
        onError: (String) -> Unit
    ) {
        if (!FirebaseAvailability.isFirebaseReady(context)) {
            onError("Google Sign-In requires google-services.json in this build. You can still manage custom API models locally.")
            return
        }
        val activity = context.findActivity() ?: run {
            onError("Unable to launch Google Sign-In without an Activity context.")
            return
        }
        val clientId = FirebaseAvailability.readGeneratedStringSafely(context, "default_web_client_id")
            ?: run {
                onError("Google Sign-In client ID (default_web_client_id) is missing in this build.")
                return
            }

        val credentialManager = CredentialManager.create(context)
        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        onLoading(true)
        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onLoading(false)
                    onSuccess(currentOwnerState(context))
                } else {
                    onLoading(false)
                    onError("Unexpected credential type returned.")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
                onLoading(false)
                onError("Sign-in cancelled. Please select a Google account to continue.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Google Sign-In failed", e)
                onLoading(false)
                onError(e.localizedMessage ?: "Google Sign-In failed.")
            }
        }
    }

    fun signOut(
        context: Context,
        scope: CoroutineScope,
        onComplete: (OwnerAuthState) -> Unit
    ) {
        scope.launch {
            withContext(NonCancellable) {
                runCatching {
                    CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
                }.onFailure {
                    Log.w(TAG, "Failed to clear credential state: ${it.message}")
                }
                if (FirebaseAvailability.isFirebaseReady(context)) {
                    runCatching { Firebase.auth.signOut() }
                }
                onComplete(currentOwnerState(context))
            }
        }
    }
}
