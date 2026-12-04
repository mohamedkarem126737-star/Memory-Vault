package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.model.MemorySummary
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "guest_memories")
data class GuestMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val encryptedContent: String,
    val passwordSalt: String,
    val passwordHash: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
)

fun GuestMemoryEntity.toSummary(): MemorySummary =
    MemorySummary(
        id = id.toString(),
        title = title,
        encryptedContent = encryptedContent,
        passwordSalt = passwordSalt,
        passwordHash = passwordHash,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        isCloud = false,
    )

@Dao
interface GuestMemoryDao {
    @Query("SELECT * FROM guest_memories ORDER BY createdAtMillis DESC")
    fun observeAll(): Flow<List<GuestMemoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(memory: GuestMemoryEntity): Long

    @Query(
        "UPDATE guest_memories SET title = :title, encryptedContent = :encryptedContent, " +
            "passwordSalt = :passwordSalt, passwordHash = :passwordHash, updatedAtMillis = :updatedAtMillis " +
            "WHERE id = :id"
    )
    suspend fun updateMemory(
        id: Long,
        title: String,
        encryptedContent: String,
        passwordSalt: String,
        passwordHash: String,
        updatedAtMillis: Long,
    )

    @Query("DELETE FROM guest_memories WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Database(entities = [GuestMemoryEntity::class], version = 1, exportSchema = false)
abstract class GuestVaultDatabase : RoomDatabase() {
    abstract fun guestMemoryDao(): GuestMemoryDao

    companion object {
        @Volatile
        private var instance: GuestVaultDatabase? = null

        fun getInstance(context: Context): GuestVaultDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    GuestVaultDatabase::class.java,
                    "guest_vault.db",
                ).build().also { instance = it }
            }
        }
    }
}
