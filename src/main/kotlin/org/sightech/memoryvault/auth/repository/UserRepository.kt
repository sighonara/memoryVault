package org.sightech.memoryvault.auth.repository

import org.sightech.memoryvault.auth.entity.Tier
import org.sightech.memoryvault.auth.entity.User
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface UserRepository : JpaRepository<User, UUID> {
    fun findByEmailAndDeletedAtIsNull(email: String): User?
    fun findByEmailIgnoreCaseAndDeletedAtIsNull(email: String): User?
    fun findByEmailIgnoreCase(email: String): User?
    fun findByIdAndDeletedAtIsNull(id: UUID): User?
    fun findAllByTierAndDeletedAtIsNull(tier: Tier): List<User>
    fun findByStripeCustomerIdAndDeletedAtIsNull(stripeCustomerId: String): User?
    fun findAllByDeletedAtIsNull(): List<User>
}
