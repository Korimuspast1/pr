package com.frament.numera.data.model

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot

enum class ListingType(val key: String) {
    SALE("sale"),
    AUCTION("auction");

    companion object {
        fun fromKey(key: String?): ListingType = entries.firstOrNull { it.key == key } ?: SALE
    }
}

enum class Currency(val code: String) {
    TON("TON"),
    USDT("USDT"),
    RUB("RUB"),
    USD("USD");

    companion object {
        fun fromCode(code: String?): Currency = entries.firstOrNull { it.code == code } ?: TON
    }
}

/** One number offered on the marketplace. Mirrors a document in the `listings` collection. */
data class Listing(
    val id: String,
    val number: String,
    val type: ListingType,
    val price: Double,
    val currency: Currency,
    val description: String,
    /** Auction length; 0 for fixed-price sales. */
    val durationHours: Long,
    val sellerId: String,
    val sellerName: String,
    val sellerHandle: String,
    /** Epoch millis, written by the server (`serverTimestamp()`). 0 while the write is pending. */
    val createdAt: Long,
) {
    /** Epoch millis when an auction closes, or null for fixed-price sales. */
    val endsAt: Long?
        get() = if (type == ListingType.AUCTION && durationHours > 0) {
            createdAt + durationHours * 3_600_000L
        } else {
            null
        }

    companion object {
        const val COLLECTION = "listings"

        fun fromDocument(doc: DocumentSnapshot): Listing? {
            val data = doc.data ?: return null
            val number = data["number"] as? String ?: return null
            val price = (data["price"] as? Number)?.toDouble() ?: return null
            val sellerId = data["sellerId"] as? String ?: return null
            return Listing(
                id = doc.id,
                number = number,
                type = ListingType.fromKey(data["type"] as? String),
                price = price,
                currency = Currency.fromCode(data["currency"] as? String),
                description = data["description"] as? String ?: "",
                durationHours = (data["durationHours"] as? Number)?.toLong() ?: 0L,
                sellerId = sellerId,
                sellerName = data["sellerName"] as? String ?: "",
                sellerHandle = data["sellerHandle"] as? String ?: "",
                createdAt = (data["createdAt"] as? Timestamp)?.toDate()?.time ?: 0L,
            )
        }
    }
}

/** What the "Sell" form produces; becomes a `listings` document. */
data class NewListing(
    val number: String,
    val type: ListingType,
    val price: Double,
    val currency: Currency,
    val description: String,
    val durationHours: Long,
)

/** Public part of a user; mirrors `users/{uid}`. */
data class UserProfile(
    val uid: String,
    val displayName: String,
    val handle: String,
    val email: String,
    val createdAt: Long,
) {
    companion object {
        const val COLLECTION = "users"

        fun fromDocument(doc: DocumentSnapshot): UserProfile? {
            val data = doc.data ?: return null
            return UserProfile(
                uid = doc.id,
                displayName = data["displayName"] as? String ?: "",
                handle = data["handle"] as? String ?: "",
                email = data["email"] as? String ?: "",
                createdAt = (data["createdAt"] as? Timestamp)?.toDate()?.time ?: 0L,
            )
        }
    }
}
