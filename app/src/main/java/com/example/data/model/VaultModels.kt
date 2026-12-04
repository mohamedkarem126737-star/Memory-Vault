package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class TeamRole(val wireValue: String) {
    OWNER("owner"),
    DEVELOPER("developer");

    companion object {
        fun fromWire(raw: String?): TeamRole {
            return entries.firstOrNull { it.wireValue.equals(raw, ignoreCase = true) } ?: DEVELOPER
        }
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class LockedMemory(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val encryptedContent: String = "",
    val passwordSalt: String = "",
    val passwordHash: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class TeamMember(
    @DocumentId val id: String = "",
    val email: String = "",
    val displayName: String = "",
    val role: String = TeamRole.DEVELOPER.wireValue,
    val addedByUid: String = "",
    val addedByEmail: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun resolvedRole(): TeamRole = TeamRole.fromWire(role)
}

@Keep
@IgnoreExtraProperties
data class AppAnnouncement(
    @DocumentId val id: String = "",
    val title: String = "",
    val message: String = "",
    val updatedByEmail: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

data class MemorySummary(
    val id: String,
    val title: String,
    val encryptedContent: String,
    val passwordSalt: String,
    val passwordHash: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isCloud: Boolean,
)

fun LockedMemory.toSummary(): MemorySummary {
    val createdMs = createdAt?.toDate()?.time ?: System.currentTimeMillis()
    val updatedMs = updatedAt?.toDate()?.time ?: createdMs
    return MemorySummary(
        id = id,
        title = title,
        encryptedContent = encryptedContent,
        passwordSalt = passwordSalt,
        passwordHash = passwordHash,
        createdAtMillis = createdMs,
        updatedAtMillis = updatedMs,
        isCloud = true,
    )
}
