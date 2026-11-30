package com.google.firebase

import java.util.Date

open class FirebaseException(message: String?) : Exception(message)

class Timestamp {
    fun toDate(): Date = Date()
    fun getSeconds(): Long = 0L
    fun getNanoseconds(): Int = 0
}

class FirebaseApp {
    val name: String get() = "[DEFAULT]"
    val options: FirebaseOptions get() = FirebaseOptions()

    companion object {
        @JvmStatic fun getInstance(): FirebaseApp = FirebaseApp()
        @JvmStatic fun getApps(context: android.content.Context): List<FirebaseApp> = emptyList()
    }
}

class FirebaseOptions {
    val applicationId: String get() = ""
    val apiKey: String get() = ""
    val projectId: String get() = ""
    val storageBucket: String get() = ""
    val gcmSenderId: String get() = ""
}
