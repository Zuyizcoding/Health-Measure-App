package com.example.healthmeasureapp.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthmeasureapp.data.HealthServicesRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

// ── UI State ─────────────────────────────────────────────────────────────────

data class ExerciseUiState(
    /** mm:ss formatted elapsed active time */
    val elapsedTime: String = "00:00",
    /** Heart rate in BPM, "--" when unavailable */
    val heartRate: String = "--",
    /** Total calories in kcal */
    val calories: String = "--",
    /** Total distance in km */
    val distance: String = "--",
    /** Lap counter */
    val laps: Int = 0,
    /** True while the exercise is actively running (not paused) */
    val isActive: Boolean = false,
    /** True while the exercise is paused (started but suspended) */
    val isPaused: Boolean = false,
    /** False when ExerciseType.RUNNING is not supported on this device */
    val isExerciseAvailable: Boolean = true,
    val error: String? = null
)

// ── ViewModel ─────────────────────────────────────────────────────────────────

class ExerciseViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = HealthServicesRepository(application)

    private val _uiState = MutableStateFlow(ExerciseUiState())
    val uiState: StateFlow<ExerciseUiState> = _uiState.asStateFlow()

    // Tracks the last known active duration checkpoint for the timer
    private var activeDuration: Duration = Duration.ZERO
    private var checkpointTime: Instant = Instant.now()
    private var timerJob: Job? = null

    // ── Init ──────────────────────────────────────────────────────────────────

    init {
        checkAvailability()
        observeExerciseUpdates()
        observeLapSummaries()
    }

    private fun checkAvailability() {
        viewModelScope.launch {
            val available = repository.isExerciseAvailable()
            _uiState.update { it.copy(isExerciseAvailable = available) }
        }
    }

    // ── Observe Flows ─────────────────────────────────────────────────────────

    private fun observeExerciseUpdates() {
        repository.exerciseUpdates
            .onEach { update -> handleExerciseUpdate(update) }
            .catch { e -> _uiState.update { it.copy(error = e.message) } }
            .launchIn(viewModelScope)
    }

    private fun observeLapSummaries() {
        repository.lapSummaries
            .onEach { _uiState.update { it.copy(laps = it.laps + 1) } }
            .catch { /* silently ignore lap flow errors */ }
            .launchIn(viewModelScope)
    }

    // ── Exercise Update Handler ───────────────────────────────────────────────

    private fun handleExerciseUpdate(update: androidx.health.services.client.data.ExerciseUpdate) {
        val metrics = update.latestMetrics

        // ── Heart Rate ────────────────────────────────────────────────────────
        val hrSamples = metrics.getData(androidx.health.services.client.data.DataType.HEART_RATE_BPM)
        val heartRate = hrSamples.lastOrNull()?.value?.toInt()?.toString() ?: _uiState.value.heartRate

        // ── Calories ─────────────────────────────────────────────────────────
        val calPoint = metrics.getData(androidx.health.services.client.data.DataType.CALORIES_TOTAL)
        val calories = calPoint?.total?.let { String.format("%.0f", it) } ?: _uiState.value.calories

        // ── Distance ─────────────────────────────────────────────────────────
        val distPoint = metrics.getData(androidx.health.services.client.data.DataType.DISTANCE_TOTAL)
        val distance = distPoint?.total?.let { String.format("%.2f", it / 1000.0) } ?: _uiState.value.distance

        // ── Active Duration (for timer) ───────────────────────────────────────
        update.activeDurationCheckpoint?.let { checkpoint ->
            activeDuration = checkpoint.activeDuration
            checkpointTime = checkpoint.time
        }

        // ── Exercise State ────────────────────────────────────────────────────
        val state = update.exerciseStateInfo.state
        val isActive = state == androidx.health.services.client.data.ExerciseState.ACTIVE
        val isPaused = state == androidx.health.services.client.data.ExerciseState.USER_PAUSED ||
                state == androidx.health.services.client.data.ExerciseState.AUTO_PAUSED

        // Control the live timer coroutine
        if (isActive) startTimerTick() else stopTimerTick()

        _uiState.update {
            it.copy(
                heartRate = heartRate,
                calories = calories,
                distance = distance,
                isActive = isActive,
                isPaused = isPaused
            )
        }
    }

    // ── Timer ─────────────────────────────────────────────────────────────────

    private fun startTimerTick() {
        if (timerJob?.isActive == true) return
        timerJob = viewModelScope.launch {
            while (true) {
                val elapsed = activeDuration + Duration.between(checkpointTime, Instant.now())
                _uiState.update { it.copy(elapsedTime = formatDuration(elapsed)) }
                delay(1_000L)
            }
        }
    }

    private fun stopTimerTick() {
        timerJob?.cancel()
        timerJob = null
        // Show the last known active duration (frozen while paused/stopped)
        _uiState.update { it.copy(elapsedTime = formatDuration(activeDuration)) }
    }

    private fun formatDuration(duration: Duration): String {
        val totalSeconds = duration.seconds.coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format("%02d:%02d", minutes, seconds)
    }

    // ── Controls ──────────────────────────────────────────────────────────────

    fun startExercise() {
        viewModelScope.launch {
            try {
                repository.startExercise()
                // State will update via exerciseUpdates flow
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Failed to start: ${e.message}") }
            }
        }
    }

    fun pauseExercise() {
        viewModelScope.launch {
            try {
                repository.pauseExercise()
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Failed to pause: ${e.message}") }
            }
        }
    }

    fun resumeExercise() {
        viewModelScope.launch {
            try {
                repository.resumeExercise()
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Failed to resume: ${e.message}") }
            }
        }
    }

    fun endExercise() {
        viewModelScope.launch {
            try {
                repository.endExercise()
                stopTimerTick()
                activeDuration = Duration.ZERO
                _uiState.update {
                    it.copy(isActive = false, isPaused = false, elapsedTime = "00:00")
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Failed to end: ${e.message}") }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
    }
}
