package com.example.voicechanger

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.voicechanger.audio.VoiceChangerEngine
import com.example.voicechanger.audio.VoiceEffect
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

class MainActivity : AppCompatActivity() {

    private lateinit var engine: VoiceChangerEngine
    private lateinit var chipGroup: ChipGroup
    private lateinit var statusText: TextView
    private lateinit var toggleButton: MaterialButton

    private var selectedEffect = VoiceEffect.CHIPMUNK

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startEngine()
            } else {
                statusText.text = "Bạn cần cấp quyền micro để sử dụng app"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        engine = VoiceChangerEngine()
        chipGroup = findViewById(R.id.chipGroup)
        statusText = findViewById(R.id.statusText)
        toggleButton = findViewById(R.id.toggleButton)

        buildEffectChips()
        refreshStatus()

        toggleButton.setOnClickListener {
            if (engine.isRunning) {
                stopEngine()
            } else {
                ensurePermissionThenStart()
            }
        }

        findViewById<MaterialButton>(R.id.voipButton).setOnClickListener {
            startActivity(Intent(this, CallActivity::class.java))
        }
    }

    override fun onDestroy() {
        engine.stop()
        super.onDestroy()
    }

    private fun buildEffectChips() {
        VoiceEffect.entries.forEach { effect ->
            val chip = Chip(this).apply {
                text = effect.label
                isCheckable = true
                isChecked = effect == selectedEffect
                id = View.generateViewId()
                setOnClickListener {
                    selectedEffect = effect
                    engine.effect = effect
                    refreshStatus()
                }
            }
            chipGroup.addView(chip)
        }
    }

    private fun ensurePermissionThenStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startEngine()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startEngine() {
        engine.effect = selectedEffect
        engine.start()
        refreshStatus()
        toggleButton.text = "Dừng"
        // Kiểm tra lỗi khởi động (AudioRecord/AudioTrack) sau một nhịp ngắn
        toggleButton.postDelayed({
            if (!engine.isRunning) {
                val err = engine.consumeError()
                toggleButton.text = "Bắt đầu nói thử"
                statusText.text = err ?: "Đã dừng"
            }
        }, 400)
    }

    private fun stopEngine() {
        engine.stop()
        toggleButton.text = "Bắt đầu nói thử"
        refreshStatus()
    }

    private fun refreshStatus() {
        statusText.text = if (engine.isRunning) {
            "Đang chạy · hiệu ứng: ${selectedEffect.label} (${selectedEffect.description})"
        } else {
            "Hiệu ứng: ${selectedEffect.label} — ${selectedEffect.description}"
        }
    }
}
