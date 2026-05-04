package com.example.healthmeasureapp.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.healthmeasureapp.databinding.ActivityMainBinding
import com.example.healthmeasureapp.viewmodel.ExerciseUiState
import com.example.healthmeasureapp.viewmodel.ExerciseViewModel
import kotlinx.coroutines.launch

/**
 * Main (and only) Activity for the Health Measure Wear OS app.
 *
 * Responsibilities:
 *  - Request BODY_SENSORS (and ACTIVITY_RECOGNITION on API 31+) at runtime
 *  - Collect [ExerciseUiState] from [ExerciseViewModel] and bind to Views
 *  - Forward button events to the ViewModel
 */
class MainActivity : ComponentActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: ExerciseViewModel by viewModels()

    // ── Permission Launcher ───────────────────────────────────────────────────

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (!allGranted) {
            Toast.makeText(this, getString(com.example.healthmeasureapp.R.string.permission_required), Toast.LENGTH_LONG).show()
        }
        // ViewModel will naturally discover availability via getCapabilitiesAsync()
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        requestRequiredPermissions()
        setupButtons()
        observeUiState()
    }

    // ── Permissions ───────────────────────────────────────────────────────────

    private fun requestRequiredPermissions() {
        val permissions = mutableListOf(Manifest.permission.BODY_SENSORS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            permissions.add(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            // BODY_SENSORS_BACKGROUND (optional — only if needed in background)
            permissions.add("android.permission.BODY_SENSORS_BACKGROUND")
        }

        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    // ── Button Setup ──────────────────────────────────────────────────────────

    private fun setupButtons() {
        binding.btnStart.setOnClickListener {
            viewModel.startExercise()
        }

        binding.btnPause.setOnClickListener {
            val state = viewModel.uiState.value
            when {
                state.isPaused  -> viewModel.resumeExercise()
                state.isActive  -> viewModel.pauseExercise()
            }
        }
    }

    // ── State Observer ────────────────────────────────────────────────────────

    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    render(state)
                }
            }
        }
    }

    private fun render(state: ExerciseUiState) {
        // ── Exercise availability ─────────────────────────────────────────────
        if (!state.isExerciseAvailable) {
            binding.tvUnavailable.visibility = View.VISIBLE
            binding.contentLayout.visibility = View.GONE
            return
        }
        binding.tvUnavailable.visibility = View.GONE
        binding.contentLayout.visibility = View.VISIBLE

        // ── Metrics ───────────────────────────────────────────────────────────
        binding.tvTimer.text    = state.elapsedTime
        binding.tvHeartRate.text = state.heartRate
        binding.tvCalories.text  = state.calories
        binding.tvDistance.text  = state.distance
        binding.tvLaps.text      = state.laps.toString()

        // ── Button states ─────────────────────────────────────────────────────
        val exerciseStarted = state.isActive || state.isPaused

        // START button: enabled only when no exercise is running
        binding.btnStart.isEnabled = !exerciseStarted
        binding.btnStart.alpha     = if (!exerciseStarted) 1f else 0.4f

        // PAUSE/RESUME button: enabled only after exercise has started
        binding.btnPause.isEnabled = exerciseStarted
        binding.btnPause.alpha     = if (exerciseStarted) 1f else 0.4f
        binding.btnPause.text = when {
            state.isPaused -> getString(com.example.healthmeasureapp.R.string.resume)
            else           -> getString(com.example.healthmeasureapp.R.string.pause)
        }

        // ── Error toast ───────────────────────────────────────────────────────
        state.error?.let {
            Toast.makeText(this, it, Toast.LENGTH_SHORT).show()
        }
    }
}
