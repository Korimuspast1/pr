package com.frament.numera.data.firebase

import com.frament.numera.data.model.UserProfile
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class UserRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(),
) {
    /** Realtime profile of one user. `value` is null while the document does not exist. */
    fun observeProfile(uid: String): Flow<Realtime<UserProfile>> = callbackFlow {
        val registration = db.collection(UserProfile.COLLECTION).document(uid)
            .addSnapshotListener { snapshot: DocumentSnapshot?, error ->
                if (snapshot != null) {
                    val profile = if (snapshot.exists()) UserProfile.fromDocument(snapshot) else null
                    trySend(Realtime(profile, snapshot.metadata.isFromCache, error))
                } else {
                    trySend(Realtime(null, false, error ?: IllegalStateException("Профиль недоступен")))
                }
            }
        awaitClose { registration.remove() }
    }

    suspend fun fetchProfile(uid: String): UserProfile? {
        val snapshot = db.collection(UserProfile.COLLECTION).document(uid).get().await()
        return if (snapshot.exists()) UserProfile.fromDocument(snapshot) else null
    }
}
