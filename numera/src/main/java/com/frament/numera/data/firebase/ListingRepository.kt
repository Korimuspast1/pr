package com.frament.numera.data.firebase

import com.frament.numera.data.model.Listing
import com.frament.numera.data.model.NewListing
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class ListingRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(),
) {
    private val collection
        get() = db.collection(Listing.COLLECTION)

    /** The feed: newest first, live-updated on every change. */
    fun observeFeed(limit: Int = 50): Flow<Realtime<List<Listing>>> = callbackFlow {
        val registration = collection
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(limit.toLong())
            .addSnapshotListener { snapshot: QuerySnapshot?, error ->
                if (snapshot != null) {
                    val items = snapshot.documents.mapNotNull { Listing.fromDocument(it) }
                    trySend(Realtime(items, snapshot.metadata.isFromCache, error))
                } else {
                    trySend(Realtime(null, false, error ?: IllegalStateException("Лента недоступна")))
                }
            }
        awaitClose { registration.remove() }
    }

    /** All listings of one seller. Sorted on the client so no composite index is needed. */
    fun observeBySeller(sellerId: String): Flow<Realtime<List<Listing>>> = callbackFlow {
        val registration = collection
            .whereEqualTo("sellerId", sellerId)
            .addSnapshotListener { snapshot: QuerySnapshot?, error ->
                if (snapshot != null) {
                    val items = snapshot.documents
                        .mapNotNull { Listing.fromDocument(it) }
                        .sortedByDescending { it.createdAt }
                    trySend(Realtime(items, snapshot.metadata.isFromCache, error))
                } else {
                    trySend(Realtime(null, false, error ?: IllegalStateException("Список недоступен")))
                }
            }
        awaitClose { registration.remove() }
    }

    fun observeOne(listingId: String): Flow<Realtime<Listing>> = callbackFlow {
        val registration = collection.document(listingId)
            .addSnapshotListener { snapshot: DocumentSnapshot?, error ->
                val listing = snapshot?.takeIf { it.exists() }?.let { Listing.fromDocument(it) }
                trySend(Realtime(listing, snapshot?.metadata?.isFromCache ?: false, error))
            }
        awaitClose { registration.remove() }
    }

    /** Writes a new listing; `createdAt` is stamped by the server so rules can verify it. */
    suspend fun create(draft: NewListing, sellerId: String, sellerName: String, sellerHandle: String): String {
        val ref = collection.document()
        val data: Map<String, Any> = mapOf(
            "number" to draft.number.trim(),
            "type" to draft.type.key,
            "price" to draft.price,
            "currency" to draft.currency.code,
            "description" to draft.description.trim(),
            "durationHours" to draft.durationHours,
            "sellerId" to sellerId,
            "sellerName" to sellerName.trim(),
            "sellerHandle" to sellerHandle.trim().lowercase(),
            "createdAt" to FieldValue.serverTimestamp(),
        )
        ref.set(data).await()
        return ref.id
    }

    suspend fun delete(listingId: String) {
        collection.document(listingId).delete().await()
    }
}
