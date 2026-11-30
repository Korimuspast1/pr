package com.frament.numera.data.firebase

import com.frament.numera.data.model.UserProfile
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class AuthRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(),
) {
    val currentUser: FirebaseUser?
        get() = auth.currentUser

    /** Emits the signed-in user or null on every auth change (sign-in, sign-out, token refresh). */
    fun observeAuthState(): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { state -> trySend(state.currentUser) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    suspend fun register(displayName: String, email: String, password: String, handle: String): FirebaseUser {
        val cleanEmail = email.trim()
        val cleanName = displayName.trim()
        val result = auth.createUserWithEmailAndPassword(cleanEmail, password).await()
        val user = result.user ?: throw IllegalStateException("Аккаунт не создан")
        user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(cleanName).build()).await()
        createProfileDocument(user, cleanName, handle.trim().lowercase(), cleanEmail)
        return user
    }

    suspend fun login(email: String, password: String): FirebaseUser {
        val result = auth.signInWithEmailAndPassword(email.trim(), password).await()
        return result.user ?: throw IllegalStateException("Не удалось войти")
    }

    suspend fun sendPasswordReset(email: String) {
        auth.sendPasswordResetEmail(email.trim()).await()
    }

    fun logout() {
        auth.signOut()
    }

    /**
     * Makes sure `users/{uid}` exists (first launch on a new device, or a registration whose
     * profile write failed). Does nothing when the document is already there.
     */
    suspend fun ensureProfile(user: FirebaseUser, fallbackHandle: String) {
        val ref = db.collection(UserProfile.COLLECTION).document(user.uid)
        if (ref.get().await().exists()) return
        val name = user.displayName?.takeIf { it.isNotBlank() }
            ?: user.email?.substringBefore('@')
            ?: "Пользователь"
        createProfileDocument(user, name, fallbackHandle, user.email ?: "")
    }

    suspend fun updateProfile(uid: String, displayName: String, handle: String) {
        db.collection(UserProfile.COLLECTION).document(uid)
            .set(
                mapOf(
                    "displayName" to displayName.trim(),
                    "handle" to handle.trim().lowercase(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
                SetOptions.merge(),
            )
            .await()
    }

    private suspend fun createProfileDocument(user: FirebaseUser, displayName: String, handle: String, email: String) {
        db.collection(UserProfile.COLLECTION).document(user.uid)
            .set(
                mapOf(
                    "uid" to user.uid,
                    "displayName" to displayName,
                    "handle" to handle,
                    "email" to email,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            )
            .await()
    }
}
