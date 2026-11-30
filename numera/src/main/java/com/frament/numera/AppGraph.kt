package com.frament.numera

import com.frament.numera.data.firebase.AuthRepository
import com.frament.numera.data.firebase.ListingRepository
import com.frament.numera.data.firebase.UserRepository

/**
 * Tiny hand-rolled dependency container. Repositories are stateless wrappers
 * around the Firebase singletons, so one instance per process is enough.
 * `lazy` keeps Firebase untouched until [NumeraApp] has applied its settings.
 */
object AppGraph {
    val auth: AuthRepository by lazy { AuthRepository() }
    val users: UserRepository by lazy { UserRepository() }
    val listings: ListingRepository by lazy { ListingRepository() }
}
