package com.google.firebase.firestore

import com.google.android.gms.tasks.Task
import java.util.Date

/** Signature-only stand-ins for firebase-firestore (BoM 33.x). Bodies never run. */
class Timestamp {
    fun toDate(): Date = Date()
    fun getSeconds(): Long = 0L
    fun getNanoseconds(): Int = 0
}

class FieldValue {
    companion object {
        @JvmStatic fun serverTimestamp(): FieldValue = FieldValue()
        @JvmStatic fun delete(): FieldValue = FieldValue()
        @JvmStatic fun increment(n: Long): FieldValue = FieldValue()
    }
}

class SetOptions private constructor() {
    companion object {
        @JvmStatic fun merge(): SetOptions = SetOptions()
    }
}

interface LocalCacheSettings

class PersistentCacheSettings : LocalCacheSettings {
    class Builder {
        fun build(): PersistentCacheSettings = PersistentCacheSettings()
    }

    companion object {
        @JvmStatic fun newBuilder(): Builder = Builder()
    }
}

class FirebaseFirestoreSettings private constructor() {
    class Builder {
        fun setLocalCacheSettings(settings: LocalCacheSettings): Builder = this
        fun setPersistenceEnabled(enabled: Boolean): Builder = this
        fun build(): FirebaseFirestoreSettings = FirebaseFirestoreSettings()
    }
}

class SnapshotMetadata {
    val isFromCache: Boolean get() = false
    val hasPendingWrites: Boolean get() = false
}

open class FirebaseFirestoreException(message: String?) : com.google.firebase.FirebaseException(message) {
    enum class Code {
        OK, CANCELLED, UNKNOWN, INVALID_ARGUMENT, DEADLINE_EXCEEDED, NOT_FOUND, ALREADY_EXISTS,
        PERMISSION_DENIED, RESOURCE_EXHAUSTED, FAILED_PRECONDITION, ABORTED, OUT_OF_RANGE,
        UNIMPLEMENTED, INTERNAL, UNAVAILABLE, DATA_LOSS, UNAUTHENTICATED,
    }

    val code: Code get() = Code.UNKNOWN
}

class ListenerRegistration {
    fun remove() {}
}

fun interface EventListener<T> {
    fun onEvent(value: T?, error: FirebaseFirestoreException?)
}

abstract class DocumentSnapshot {
    abstract val id: String
    abstract val data: Map<String, Any>?
    fun exists(): Boolean = true
    val metadata: SnapshotMetadata get() = SnapshotMetadata()
    fun get(field: String): Any? = null
    fun getString(field: String): String? = null
    fun getLong(field: String): Long? = null
    fun getDouble(field: String): Double? = null
    fun getTimestamp(field: String): Timestamp? = null
}

class QuerySnapshot {
    val documents: List<DocumentSnapshot> get() = emptyList()
    val metadata: SnapshotMetadata get() = SnapshotMetadata()
    val documentChanges: List<Any> get() = emptyList()
    fun isEmpty(): Boolean = true
}

open class Query protected constructor() {
    enum class Direction { ASCENDING, DESCENDING }

    fun whereEqualTo(field: String, value: Any?): Query = this
    fun orderBy(field: String, direction: Direction): Query = this
    fun limit(limit: Long): Query = this
    fun get(): Task<QuerySnapshot> = throw UnsupportedOperationException()
    fun addSnapshotListener(listener: EventListener<QuerySnapshot>): ListenerRegistration = ListenerRegistration()
    fun addSnapshotListener(activity: android.app.Activity, listener: EventListener<QuerySnapshot>): ListenerRegistration = ListenerRegistration()
}

class CollectionReference : Query() {
    val id: String get() = ""
    fun document(): DocumentReference = DocumentReference()
    fun document(documentPath: String): DocumentReference = DocumentReference()
    fun add(data: Map<String, Any>): Task<DocumentReference> = throw UnsupportedOperationException()
}

class DocumentReference {
    val id: String get() = ""
    val path: String get() = ""
    val parent: CollectionReference get() = CollectionReference()
    fun collection(collectionPath: String): CollectionReference = CollectionReference()
    fun set(data: Map<String, Any>): Task<Void> = throw UnsupportedOperationException()
    fun set(data: Map<String, Any>, options: SetOptions): Task<Void> = throw UnsupportedOperationException()
    fun update(data: Map<String, Any>): Task<Void> = throw UnsupportedOperationException()
    fun delete(): Task<Void> = throw UnsupportedOperationException()
    fun get(): Task<DocumentSnapshot> = throw UnsupportedOperationException()
    fun addSnapshotListener(listener: EventListener<DocumentSnapshot>): ListenerRegistration = ListenerRegistration()
    fun addSnapshotListener(activity: android.app.Activity, listener: EventListener<DocumentSnapshot>): ListenerRegistration = ListenerRegistration()
}

class FirebaseFirestore private constructor() {
    var firestoreSettings: FirebaseFirestoreSettings = FirebaseFirestoreSettings.Builder().build()
    val app: com.google.firebase.FirebaseApp get() = throw UnsupportedOperationException()
    fun collection(collectionPath: String): CollectionReference = CollectionReference()
    fun document(documentPath: String): DocumentReference = DocumentReference()
    fun <T> runTransaction(updateFunction: (Transaction) -> T): Task<T> = throw UnsupportedOperationException()
    fun batch(): WriteBatch = WriteBatch()
    fun enableNetwork(): Task<Void> = throw UnsupportedOperationException()
    fun disableNetwork(): Task<Void> = throw UnsupportedOperationException()
    fun terminate(): Task<Void> = throw UnsupportedOperationException()
    fun clearPersistence() {}

    companion object {
        @JvmStatic fun getInstance(): FirebaseFirestore = FirebaseFirestore()
        @JvmStatic fun getInstance(app: com.google.firebase.FirebaseApp): FirebaseFirestore = FirebaseFirestore()
    }
}

class Transaction {
    fun get(document: DocumentReference): DocumentSnapshot = throw UnsupportedOperationException()
    fun set(document: DocumentReference, data: Map<String, Any>): Transaction = this
    fun update(document: DocumentReference, data: Map<String, Any>): Transaction = this
    fun delete(document: DocumentReference): Transaction = this
}

class WriteBatch {
    fun set(document: DocumentReference, data: Map<String, Any>): WriteBatch = this
    fun delete(document: DocumentReference): WriteBatch = this
    fun commit(): Task<Void> = throw UnsupportedOperationException()
}
