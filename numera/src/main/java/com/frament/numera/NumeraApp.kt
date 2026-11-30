package com.frament.numera

import android.app.Application
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings

/**
 * Process-wide Firebase setup. Runs before any screen touches Firebase:
 * - Russian for system emails (password reset) and Auth error UX.
 * - Firestore keeps an on-disk cache so the feed survives restarts and offline use.
 */
class NumeraApp : Application() {

    override fun onCreate() {
        super.onCreate()
        FirebaseAuth.getInstance().setLanguageCode("ru")
        FirebaseFirestore.getInstance().firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
            .build()
    }
}
