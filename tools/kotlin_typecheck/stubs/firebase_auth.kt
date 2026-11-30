package com.google.firebase.auth

import com.google.android.gms.tasks.Task

/** Signature-only stand-ins for firebase-auth (BoM 33.x). Bodies never run. */
class FirebaseUser {
    val uid: String get() = ""
    val displayName: String? get() = null
    val email: String? get() = null
    fun updateProfile(request: UserProfileChangeRequest): Task<Void> = throw UnsupportedOperationException()
}

class UserProfileChangeRequest private constructor() {
    class Builder {
        fun setDisplayName(displayName: String?): Builder = this
        fun setPhotoUri(uri: android.net.Uri?): Builder = this
        fun build(): UserProfileChangeRequest = UserProfileChangeRequest()
    }
}

class AuthResult {
    val user: FirebaseUser? get() = null
}

class FirebaseAuth {
    val currentUser: FirebaseUser? get() = null
    fun addAuthStateListener(listener: AuthStateListener) {}
    fun removeAuthStateListener(listener: AuthStateListener) {}
    fun createUserWithEmailAndPassword(email: String, password: String): Task<AuthResult> = throw UnsupportedOperationException()
    fun signInWithEmailAndPassword(email: String, password: String): Task<AuthResult> = throw UnsupportedOperationException()
    fun sendPasswordResetEmail(email: String): Task<Void> = throw UnsupportedOperationException()
    fun signOut() {}
    fun setLanguageCode(languageCode: String) {}

    fun interface AuthStateListener {
        fun onAuthStateChanged(auth: FirebaseAuth)
    }

    companion object {
        @JvmStatic fun getInstance(): FirebaseAuth = FirebaseAuth()
        const val ERROR_EMAIL_ALREADY_IN_USE = "ERROR_EMAIL_ALREADY_IN_USE"
        const val ERROR_INVALID_CREDENTIAL = "ERROR_INVALID_CREDENTIAL"
        const val ERROR_WRONG_PASSWORD = "ERROR_WRONG_PASSWORD"
        const val ERROR_USER_NOT_FOUND = "ERROR_USER_NOT_FOUND"
        const val ERROR_WEAK_PASSWORD = "ERROR_WEAK_PASSWORD"
        const val ERROR_INVALID_EMAIL = "ERROR_INVALID_EMAIL"
        const val ERROR_NETWORK_ERROR = "ERROR_NETWORK_ERROR"
        const val ERROR_TOO_MANY_REQUESTS = "ERROR_TOO_MANY_REQUESTS"
        const val ERROR_USER_DISABLED = "ERROR_USER_DISABLED"
        const val ERROR_OPERATION_NOT_ALLOWED = "ERROR_OPERATION_NOT_ALLOWED"
    }
}

open class FirebaseAuthException(message: String?) : com.google.firebase.FirebaseException(message) {
    val errorCode: String get() = ""
}

class FirebaseAuthInvalidCredentialsException(message: String?) : FirebaseAuthException(message)
class FirebaseAuthInvalidUserException(message: String?) : FirebaseAuthException(message)
class FirebaseAuthWeakPasswordException(message: String?) : FirebaseAuthException(message)
class FirebaseAuthUserCollisionException(message: String?) : FirebaseAuthException(message)
class FirebaseNetworkException(message: String?) : FirebaseAuthException(message)
class FirebaseAuthRecentLoginRequiredException(message: String?) : FirebaseAuthException(message)
