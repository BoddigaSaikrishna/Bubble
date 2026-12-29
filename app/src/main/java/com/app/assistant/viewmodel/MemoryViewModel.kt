package com.app.assistant.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.app.assistant.db.AppDatabase
import com.app.assistant.db.CommandUsageEntity
import com.app.assistant.domain.MemoryFact
import com.app.assistant.domain.ReminderTaskItem
import com.app.assistant.repository.LocalMemoryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Manages encrypted local memories, saved reminders/tasks, and frequent command statistics.
 */
class MemoryViewModel(
    application: Application,
    private val memoryRepository: LocalMemoryRepository =
        LocalMemoryRepository(AppDatabase.getDatabase(application).memoryDao())
) : AndroidViewModel(application) {

    private val _memories = MutableStateFlow<List<MemoryFact>>(emptyList())
    val memories: StateFlow<List<MemoryFact>> = _memories.asStateFlow()

    private val _reminders = MutableStateFlow<List<ReminderTaskItem>>(emptyList())
    val reminders: StateFlow<List<ReminderTaskItem>> = _reminders.asStateFlow()

    private val _topCommands = MutableStateFlow<List<CommandUsageEntity>>(emptyList())
    val topCommands: StateFlow<List<CommandUsageEntity>> = _topCommands.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    fun refreshAll() {
        viewModelScope.launch {
            try {
                _memories.value = memoryRepository.listMemories()
                _reminders.value = memoryRepository.listReminders()
                _topCommands.value = memoryRepository.getTopCommands(limit = 8)
                _errorMessage.value = null
            } catch (e: Exception) {
                _errorMessage.value = "Unable to unlock local encrypted memory: ${e.message ?: "Keystore error"}"
            }
        }
    }

    fun addMemory(key: String, value: String, category: String) {
        viewModelScope.launch {
            try {
                memoryRepository.saveMemory(key, value, category)
                _statusMessage.value = "Saved encrypted memory locally."
                refreshAll()
            } catch (e: Exception) {
                _errorMessage.value = e.message ?: "Failed to save memory."
            }
        }
    }

    fun updateMemory(id: Long, key: String, value: String, category: String) {
        viewModelScope.launch {
            try {
                memoryRepository.updateMemory(id, key, value, category)
                _statusMessage.value = "Updated encrypted memory."
                refreshAll()
            } catch (e: Exception) {
                _errorMessage.value = e.message ?: "Failed to update memory."
            }
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch {
            memoryRepository.deleteMemory(id)
            _statusMessage.value = "Memory deleted."
            refreshAll()
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            memoryRepository.clearAllMemories()
            _statusMessage.value = "All local memories deleted."
            refreshAll()
        }
    }

    fun addReminder(title: String, displayTime: String) {
        viewModelScope.launch {
            try {
                memoryRepository.saveReminder(title, displayTime)
                _statusMessage.value = "Reminder saved locally."
                refreshAll()
            } catch (e: Exception) {
                _errorMessage.value = e.message ?: "Failed to save reminder."
            }
        }
    }

    fun toggleReminder(id: Long, completed: Boolean) {
        viewModelScope.launch {
            memoryRepository.setReminderCompleted(id, completed)
            refreshAll()
        }
    }

    fun deleteReminder(id: Long) {
        viewModelScope.launch {
            memoryRepository.deleteReminder(id)
            refreshAll()
        }
    }

    fun clearCompletedReminders() {
        viewModelScope.launch {
            memoryRepository.clearCompletedReminders()
            refreshAll()
        }
    }

    fun clearCommandStats() {
        viewModelScope.launch {
            memoryRepository.clearCommandStats()
            refreshAll()
        }
    }

    fun clearFeedback() {
        _statusMessage.value = null
        _errorMessage.value = null
    }
}

class MemoryViewModelFactory(
    private val application: Application
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MemoryViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return MemoryViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
