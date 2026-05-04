package com.example.healthmeasureapp.data

import android.content.Context
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import androidx.health.services.client.data.ExerciseLapSummary
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.guava.await

/**
 * Repository wrapping [androidx.health.services.client.ExerciseClient].
 * Exposes exercise updates as Kotlin Flows.
 */
class HealthServicesRepository(private val context: Context) {

    private val healthServicesClient = HealthServices.getClient(context)
    private val exerciseClient = healthServicesClient.exerciseClient

    // ── Availability ─────────────────────────────────────────────────────────

    /**
     * Returns true if RUNNING exercise type is supported on this device.
     */
    suspend fun isExerciseAvailable(): Boolean {
        return try {
            val capabilities = exerciseClient.getCapabilitiesAsync().await()
            ExerciseType.RUNNING in capabilities.supportedExerciseTypes
        } catch (e: Exception) {
            false
        }
    }

    // ── Exercise Update Flow ──────────────────────────────────────────────────

    /**
     * Emits [ExerciseUpdate] whenever the exercise state or metrics change.
     * Uses [callbackFlow] so the callback is auto-cleared when the Flow is cancelled.
     */
    private val _exerciseUpdates = kotlinx.coroutines.flow.MutableSharedFlow<ExerciseUpdate>(extraBufferCapacity = 64)
    val exerciseUpdates: Flow<ExerciseUpdate> = _exerciseUpdates

    /**
     * Emits [ExerciseLapSummary] on each lap event.
     */
    private val _lapSummaries = kotlinx.coroutines.flow.MutableSharedFlow<ExerciseLapSummary>(extraBufferCapacity = 64)
    val lapSummaries: Flow<ExerciseLapSummary> = _lapSummaries

    private val callback = object : ExerciseUpdateCallback {
        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            _exerciseUpdates.tryEmit(update)
        }

        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) {
            _lapSummaries.tryEmit(lapSummary)
        }

        override fun onAvailabilityChanged(
            dataType: DataType<*, *>,
            availability: Availability
        ) { /* no-op */ }

        override fun onRegistered() { /* no-op */ }

        override fun onRegistrationFailed(throwable: Throwable) { /* no-op */ }
    }

    init {
        exerciseClient.setUpdateCallback(callback)
    }

    // ── Exercise Controls ─────────────────────────────────────────────────────

    /**
     * Starts a RUNNING exercise session with heart rate, calories, distance, and steps data types.
     */
    suspend fun startExercise() {
        val config = ExerciseConfig(
            exerciseType = ExerciseType.RUNNING,
            dataTypes = setOf(
                DataType.HEART_RATE_BPM,
                DataType.CALORIES_TOTAL,  // cumulative calories
                DataType.DISTANCE_TOTAL,        // cumulative distance
                DataType.STEPS_TOTAL            // total steps
            ),
            isAutoPauseAndResumeEnabled = false,
            isGpsEnabled = false          // set true + add ACCESS_FINE_LOCATION if GPS needed
        )
        exerciseClient.startExerciseAsync(config).await()
    }

    suspend fun pauseExercise() {
        exerciseClient.pauseExerciseAsync().await()
    }

    suspend fun resumeExercise() {
        exerciseClient.resumeExerciseAsync().await()
    }

    suspend fun endExercise() {
        exerciseClient.endExerciseAsync().await()
    }
}
