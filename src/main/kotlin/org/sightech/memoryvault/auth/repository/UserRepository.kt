package org.sightech.memoryvault.auth.repository

import org.sightech.memoryvault.auth.entity.Tier
import org.sightech.memoryvault.auth.entity.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface UserRepository : JpaRepository<User, UUID> {
    fun findByEmailAndDeletedAtIsNull(email: String): User?

    // Fold with lower() on both sides, matching the users_email_lower_uq index.
    @Query("select u from User u where lower(u.email) = lower(:email) and u.deletedAt is null")
    fun findByEmailIgnoreCaseAndDeletedAtIsNull(@Param("email") email: String): User?

    @Query("select u from User u where lower(u.email) = lower(:email)")
    fun findByEmailIgnoreCase(@Param("email") email: String): User?

    fun findByIdAndDeletedAtIsNull(id: UUID): User?
    fun findAllByTierAndDeletedAtIsNull(tier: Tier): List<User>
    fun findByStripeCustomerIdAndDeletedAtIsNull(stripeCustomerId: String): User?
    fun findAllByDeletedAtIsNull(): List<User>
}
