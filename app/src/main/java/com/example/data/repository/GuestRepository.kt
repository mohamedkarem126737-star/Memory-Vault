package com.example.data.repository

import com.example.data.local.GuestMemoryDao
import com.example.data.local.GuestMemoryEntity
import com.example.data.local.toSummary
import com.example.data.model.MemorySummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class GuestRepository(private val dao: GuestMemoryDao) {

    fun observeGuestMemories(): Flow<List<MemorySummary>> =
        dao.observeAll().map { entities -> entities.map { it.toSummary() } }

    suspend fun addGuestMemory(
        title: String,
        encryptedContent: String,
        passwordSalt: String,
        passwordHash: String,
    ): Result<Unit> {
        return try {
            val now = System.currentTimeMillis()
            dao.insert(
                GuestMemoryEntity(
                    title = title.trim(),
                    encryptedContent = encryptedContent,
                    passwordSalt = passwordSalt,
                    passwordHash = passwordHash,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                )
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateGuestMemory(
        id: Long,
        title: String,
        encryptedContent: String,
        passwordSalt: String,
        passwordHash: String,
    ): Result<Unit> {
        return try {
            dao.updateMemory(
                id = id,
                title = title.trim(),
                encryptedContent = encryptedContent,
                passwordSalt = passwordSalt,
                passwordHash = passwordHash,
                updatedAtMillis = System.currentTimeMillis(),
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteGuestMemory(id: Long): Result<Unit> {
        return try {
            dao.deleteById(id)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
