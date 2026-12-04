package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.model.AppAnnouncement
import com.example.data.model.LockedMemory
import com.example.data.model.TeamMember
import com.example.data.model.TeamRole
import com.example.data.remote.OperationType
import com.example.data.remote.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class VaultRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        const val BOOTSTRAP_OWNER_EMAIL = "mohamedkarem126737@gmail.com"
        private const val ANNOUNCEMENT_DOC_ID = "announcement"
    }

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun isBootstrapOwner(email: String?, emailVerified: Boolean): Boolean {
        return emailVerified && email?.trim()?.equals(BOOTSTRAP_OWNER_EMAIL, ignoreCase = true) == true
    }

    suspend fun ensureUserProfile(user: FirebaseUser): Result<Unit> {
        val docPath = "users/${user.uid}"
        return try {
            val uid = requireUserId()
            check(uid == user.uid) { "Signed-in user mismatch." }
            val docRef = db.collection("users").document(uid)
            val existingSnap = docRef.get().await()
            val safeName = (user.displayName?.trim()?.takeIf { it.isNotEmpty() }
                ?: user.email?.substringBefore("@")
                ?: "Memory User").take(80)
            val safeEmail = (user.email?.trim()?.lowercase() ?: "").take(120)

            if (existingSnap.exists()) {
                docRef.update(
                    mapOf(
                        "displayName" to safeName,
                        "email" to safeEmail,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "displayName" to safeName,
                        "email" to safeEmail,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    fun observeCloudMemories(userId: String): Flow<List<LockedMemory>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user changed; refusing cross-user listener." }
        val path = "users/$uid/memories"
        emitAll(
            db.collection("users").document(uid).collection("memories")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        LockedMemory::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun addCloudMemory(
        title: String,
        encryptedContent: String,
        passwordSalt: String,
        passwordHash: String,
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim()
            require(cleanTitle.length in 1..120) { "Title must be between 1 and 120 characters." }
            require(encryptedContent.length in 1..30000) { "Memory content exceeds size limit." }
            require(passwordSalt.length in 8..128) { "Invalid salt length." }
            require(passwordHash.length in 16..256) { "Invalid hash length." }

            val docRef = db.collection("users").document(uid).collection("memories").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "encryptedContent" to encryptedContent,
                "passwordSalt" to passwordSalt,
                "passwordHash" to passwordHash,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateCloudMemory(
        memoryId: String,
        title: String,
        encryptedContent: String,
        passwordSalt: String,
        passwordHash: String,
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories/$memoryId"
        return try {
            val uid = requireUserId()
            require(memoryId.isNotBlank()) { "Memory ID must not be blank." }
            val cleanTitle = title.trim()
            require(cleanTitle.length in 1..120) { "Title must be between 1 and 120 characters." }
            require(encryptedContent.length in 1..30000) { "Memory content exceeds size limit." }

            val docRef = db.collection("users").document(uid).collection("memories").document(memoryId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "title" to cleanTitle,
                    "encryptedContent" to encryptedContent,
                    "passwordSalt" to passwordSalt,
                    "passwordHash" to passwordHash,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteCloudMemory(memoryId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories/$memoryId"
        return try {
            val uid = requireUserId()
            require(memoryId.isNotBlank()) { "Memory ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("memories").document(memoryId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    fun observeCurrentUserRole(userEmail: String?, emailVerified: Boolean): Flow<TeamRole?> = flow {
        val uid = requireUserId()
        if (isBootstrapOwner(userEmail, emailVerified)) {
            emit(TeamRole.OWNER)
            return@flow
        }
        val normalizedEmail = userEmail?.trim()?.lowercase()
        if (normalizedEmail.isNullOrBlank() || !emailVerified) {
            emit(null)
            return@flow
        }
        val path = "teamMembers"
        emitAll(
            db.collection("teamMembers")
                .whereEqualTo("email", normalizedEmail)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        TeamMember::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ).firstOrNull()?.resolvedRole()
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    emit(null)
                }
        )
    }

    fun observeAllTeamMembers(): Flow<List<TeamMember>> = flow {
        val uid = requireUserId()
        val path = "teamMembers"
        emitAll(
            db.collection("teamMembers")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        TeamMember::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertTeamMember(email: String, displayName: String, role: TeamRole): Result<Unit> {
        val cleanEmail = email.trim().lowercase()
        val cleanName = displayName.trim().ifEmpty { cleanEmail.substringBefore("@") }.take(80)
        val memberId = memberDocId(cleanEmail)
        val docPath = "teamMembers/$memberId"
        return try {
            val uid = requireUserId()
            val ownerEmail = auth.currentUser?.email?.trim()?.lowercase()
                ?: error("Authenticated email missing.")
            require(cleanEmail.length in 3..120 && cleanEmail.contains("@")) {
                "Invalid email address."
            }

            val docRef = db.collection("teamMembers").document(memberId)
            val existingSnap = docRef.get().await()
            if (existingSnap.exists()) {
                docRef.update(
                    mapOf(
                        "email" to cleanEmail,
                        "displayName" to cleanName,
                        "role" to role.wireValue,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "email" to cleanEmail,
                        "displayName" to cleanName,
                        "role" to role.wireValue,
                        "addedByUid" to uid,
                        "addedByEmail" to ownerEmail,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun removeTeamMember(memberId: String): Result<Unit> {
        val docPath = "teamMembers/$memberId"
        return try {
            requireUserId()
            require(memberId.isNotBlank()) { "Member ID must not be blank." }
            db.collection("teamMembers").document(memberId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    fun observeAnnouncement(): Flow<AppAnnouncement?> = flow {
        val uid = requireUserId()
        val path = "appConfig/$ANNOUNCEMENT_DOC_ID"
        emitAll(
            db.collection("appConfig").document(ANNOUNCEMENT_DOC_ID)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            AppAnnouncement::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    emit(null)
                }
        )
    }

    suspend fun updateAnnouncement(title: String, message: String): Result<Unit> {
        val docPath = "appConfig/$ANNOUNCEMENT_DOC_ID"
        return try {
            requireUserId()
            val ownerEmail = auth.currentUser?.email?.trim()?.lowercase()
                ?: error("Authenticated email missing.")
            val cleanTitle = title.trim().take(120)
            val cleanMessage = message.trim().take(500)
            val docRef = db.collection("appConfig").document(ANNOUNCEMENT_DOC_ID)
            val exists = docRef.get().await().exists()
            val payload = mapOf(
                "title" to cleanTitle,
                "message" to cleanMessage,
                "updatedByEmail" to ownerEmail,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (exists) {
                docRef.update(payload).await()
            } else {
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    private fun memberDocId(email: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(email.trim().lowercase().toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }.take(32)
        return "member_$hex"
    }
}
