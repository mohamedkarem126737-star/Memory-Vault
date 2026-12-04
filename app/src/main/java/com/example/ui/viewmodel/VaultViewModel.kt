package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.crypto.MemoryCrypto
import com.example.data.model.AppAnnouncement
import com.example.data.model.MemorySummary
import com.example.data.model.TeamMember
import com.example.data.model.TeamRole
import com.example.data.model.toSummary
import com.example.data.repository.GuestRepository
import com.example.data.repository.VaultRepository
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class VaultActionFeedback(
    val isBusy: Boolean = false,
    val lockedSuccessTitle: String? = null,
    val unlockedMemory: UnlockedMemoryView? = null,
    val unlockError: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

data class UnlockedMemoryView(
    val summary: MemorySummary,
    val plainDescription: String,
    val currentPassword: String,
)

class VaultViewModel(
    private val vaultRepository: VaultRepository?,
    private val guestRepository: GuestRepository,
    private val currentUserId: String?,
    private val currentUserEmail: String?,
    private val isEmailVerified: Boolean,
    val isGuestMode: Boolean,
    firebaseUser: FirebaseUser?,
) : ViewModel() {

    val isBootstrapOwner: Boolean = !isGuestMode &&
        vaultRepository?.isBootstrapOwner(currentUserEmail, isEmailVerified) == true

    private val _feedback = MutableStateFlow(VaultActionFeedback())
    val feedback: StateFlow<VaultActionFeedback> = _feedback.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    init {
        if (!isGuestMode && firebaseUser != null && vaultRepository != null) {
            viewModelScope.launch {
                vaultRepository.ensureUserProfile(firebaseUser)
            }
        }
    }

    val memoriesState: StateFlow<UiState<List<MemorySummary>>> = observeMemoriesFlow()
        .map<List<MemorySummary>, UiState<List<MemorySummary>>> { list ->
            UiState.Success(list.sortedByDescending { it.createdAtMillis })
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing memories", rootError)
            emit(UiState.Error(rootError.message ?: "Failed to load saved memories."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading,
        )

    val currentRole: StateFlow<TeamRole?> = if (!isGuestMode && vaultRepository != null && !currentUserId.isNullOrBlank()) {
        vaultRepository.observeCurrentUserRole(currentUserEmail, isEmailVerified)
            .catch { error ->
                if (error is CancellationException) throw error
                emit(null)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = if (isBootstrapOwner) TeamRole.OWNER else null,
            )
    } else {
        MutableStateFlow(null)
    }

    val teamMembers: StateFlow<List<TeamMember>> = if (isBootstrapOwner && vaultRepository != null) {
        vaultRepository.observeAllTeamMembers()
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                emit(emptyList())
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )
    } else {
        MutableStateFlow(emptyList())
    }

    val announcement: StateFlow<AppAnnouncement?> = if (!isGuestMode && vaultRepository != null && !currentUserId.isNullOrBlank()) {
        vaultRepository.observeAnnouncement()
            .catch { error ->
                if (error is CancellationException) throw error
                emit(null)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )
    } else {
        MutableStateFlow(null)
    }

    private fun observeMemoriesFlow(): Flow<List<MemorySummary>> {
        if (isGuestMode) {
            return guestRepository.observeGuestMemories()
        }
        val uid = currentUserId
        val repo = vaultRepository
        if (uid.isNullOrBlank() || repo == null) {
            return flowOf(emptyList())
        }
        return repo.observeCloudMemories(uid).map { list -> list.map { it.toSummary() } }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun createAndLockMemory(title: String, description: String, password: String) {
        val cleanTitle = title.trim()
        val cleanDescription = description.trim()
        if (cleanTitle.isEmpty() || cleanDescription.isEmpty() || password.isEmpty()) {
            _feedback.update { it.copy(errorMessage = "Please enter a title, description, and password.") }
            return
        }
        if (cleanTitle.length > 120) {
            _feedback.update { it.copy(errorMessage = "Memory title must be 120 characters or fewer.") }
            return
        }

        viewModelScope.launch {
            _feedback.update { it.copy(isBusy = true, errorMessage = null, lockedSuccessTitle = null) }
            val encrypted = withContext(Dispatchers.Default) {
                MemoryCrypto.lockMemory(cleanDescription, password)
            }
            val result = if (isGuestMode || vaultRepository == null) {
                guestRepository.addGuestMemory(
                    title = cleanTitle,
                    encryptedContent = encrypted.encryptedContent,
                    passwordSalt = encrypted.passwordSalt,
                    passwordHash = encrypted.passwordHash,
                )
            } else {
                vaultRepository.addCloudMemory(
                    title = cleanTitle,
                    encryptedContent = encrypted.encryptedContent,
                    passwordSalt = encrypted.passwordSalt,
                    passwordHash = encrypted.passwordHash,
                )
            }
            result.fold(
                onSuccess = {
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            lockedSuccessTitle = cleanTitle,
                        )
                    }
                },
                onFailure = { e ->
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = e.localizedMessage ?: "Failed to save memory.",
                        )
                    }
                },
            )
        }
    }

    fun attemptUnlockMemory(memory: MemorySummary, password: String) {
        if (password.isEmpty()) {
            _feedback.update { it.copy(unlockError = "Please enter the memory password first.") }
            return
        }
        viewModelScope.launch {
            _feedback.update { it.copy(isBusy = true, unlockError = null) }
            val decrypted = withContext(Dispatchers.Default) {
                MemoryCrypto.unlockMemory(
                    encryptedContent = memory.encryptedContent,
                    passwordSalt = memory.passwordSalt,
                    passwordHash = memory.passwordHash,
                    candidatePassword = password,
                )
            }
            if (decrypted != null) {
                _feedback.update {
                    it.copy(
                        isBusy = false,
                        unlockError = null,
                        unlockedMemory = UnlockedMemoryView(
                            summary = memory,
                            plainDescription = decrypted,
                            currentPassword = password,
                        ),
                    )
                }
            } else {
                _feedback.update {
                    it.copy(
                        isBusy = false,
                        unlockError = "Incorrect password. Please try again.",
                    )
                }
            }
        }
    }

    fun updateUnlockedMemory(
        memory: MemorySummary,
        newTitle: String,
        newDescription: String,
        newPassword: String,
    ) {
        val cleanTitle = newTitle.trim()
        val cleanDescription = newDescription.trim()
        if (cleanTitle.isEmpty() || cleanDescription.isEmpty() || newPassword.isEmpty()) {
            _feedback.update { it.copy(errorMessage = "Fields cannot be empty.") }
            return
        }
        viewModelScope.launch {
            _feedback.update { it.copy(isBusy = true, errorMessage = null) }
            val encrypted = withContext(Dispatchers.Default) {
                MemoryCrypto.lockMemory(cleanDescription, newPassword)
            }
            val result = if (!memory.isCloud || vaultRepository == null) {
                val idLong = memory.id.toLongOrNull() ?: 0L
                guestRepository.updateGuestMemory(
                    id = idLong,
                    title = cleanTitle,
                    encryptedContent = encrypted.encryptedContent,
                    passwordSalt = encrypted.passwordSalt,
                    passwordHash = encrypted.passwordHash,
                )
            } else {
                vaultRepository.updateCloudMemory(
                    memoryId = memory.id,
                    title = cleanTitle,
                    encryptedContent = encrypted.encryptedContent,
                    passwordSalt = encrypted.passwordSalt,
                    passwordHash = encrypted.passwordHash,
                )
            }
            result.fold(
                onSuccess = {
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            unlockedMemory = null,
                            lockedSuccessTitle = cleanTitle,
                        )
                    }
                },
                onFailure = { e ->
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = e.localizedMessage ?: "Failed to update memory.",
                        )
                    }
                },
            )
        }
    }

    fun deleteMemory(memory: MemorySummary) {
        viewModelScope.launch {
            _feedback.update { it.copy(isBusy = true, errorMessage = null) }
            val result = if (!memory.isCloud || vaultRepository == null) {
                val idLong = memory.id.toLongOrNull() ?: 0L
                guestRepository.deleteGuestMemory(idLong)
            } else {
                vaultRepository.deleteCloudMemory(memory.id)
            }
            result.fold(
                onSuccess = {
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            unlockedMemory = null,
                            statusMessage = "Memory deleted.",
                        )
                    }
                },
                onFailure = { e ->
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = e.localizedMessage ?: "Failed to delete memory.",
                        )
                    }
                },
            )
        }
    }

    fun addOrUpdateTeamMember(email: String, displayName: String, role: TeamRole) {
        val repo = vaultRepository ?: return
        if (!isBootstrapOwner) {
            _feedback.update { it.copy(errorMessage = "Only the root owner can manage team roles.") }
            return
        }
        viewModelScope.launch {
            _feedback.update { it.copy(isBusy = true, errorMessage = null) }
            val result = repo.upsertTeamMember(email, displayName, role)
            result.fold(
                onSuccess = {
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = "Team role saved.",
                        )
                    }
                },
                onFailure = { e ->
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = e.localizedMessage ?: "Failed to save team member.",
                        )
                    }
                },
            )
        }
    }

    fun removeTeamMember(memberId: String) {
        val repo = vaultRepository ?: return
        if (!isBootstrapOwner) return
        viewModelScope.launch {
            _feedback.update { it.copy(isBusy = true, errorMessage = null) }
            repo.removeTeamMember(memberId).fold(
                onSuccess = {
                    _feedback.update {
                        it.copy(isBusy = false, statusMessage = "Team member removed.")
                    }
                },
                onFailure = { e ->
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = e.localizedMessage ?: "Failed to remove member.",
                        )
                    }
                },
            )
        }
    }

    fun publishAnnouncement(title: String, message: String) {
        val repo = vaultRepository ?: return
        if (!isBootstrapOwner) return
        viewModelScope.launch {
            _feedback.update { it.copy(isBusy = true, errorMessage = null) }
            repo.updateAnnouncement(title, message).fold(
                onSuccess = {
                    _feedback.update {
                        it.copy(isBusy = false, statusMessage = "App announcement updated.")
                    }
                },
                onFailure = { e ->
                    _feedback.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = e.localizedMessage ?: "Failed to update announcement.",
                        )
                    }
                },
            )
        }
    }

    fun dismissLockedSuccess() {
        _feedback.update { it.copy(lockedSuccessTitle = null) }
    }

    fun lockCurrentMemoryView() {
        _feedback.update { it.copy(unlockedMemory = null, unlockError = null) }
    }

    fun clearUnlockError() {
        _feedback.update { it.copy(unlockError = null) }
    }

    fun clearMessages() {
        _feedback.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private companion object {
        const val TAG = "VaultViewModel"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
