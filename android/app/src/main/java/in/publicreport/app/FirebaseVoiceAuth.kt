package `in`.publicreport.app

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.resume

internal object FirebaseVoiceAuth {
    suspend fun idToken(): String = withTimeoutOrNull(15_000) {
        val auth = FirebaseAuth.getInstance()
        val user = auth.currentUser ?: auth.signInAnonymously().awaitResult().user
        check(user != null && user.isAnonymous) { "Missing anonymous Firebase user" }
        checkNotNull(user.getIdToken(false).awaitResult().token) { "Missing Firebase ID token" }
    } ?: error("Firebase voice sign-in timed out")

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            if (task.isSuccessful) {
                continuation.resume(task.result)
            } else {
                continuation.resumeWithException(task.exception ?: IllegalStateException("Firebase task ended early"))
            }
        }
    }
}
