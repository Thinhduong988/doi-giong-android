package com.example.voicechanger

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.voicechanger.audio.VoiceEffect
import com.example.voicechanger.call.LocalIp
import com.example.voicechanger.call.UdpCallEngine
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

class CallActivity : AppCompatActivity(), UdpCallEngine.Listener {

    private lateinit var effectChipGroup: ChipGroup
    private lateinit var localIpText: TextView
    private lateinit var ipInput: EditText
    private lateinit var hostButton: MaterialButton
    private lateinit var callButton: MaterialButton
    private lateinit var hangUpButton: MaterialButton
    private lateinit var callStatusText: TextView

    private var selectedEffect = VoiceEffect.CHIPMUNK
    private var engine: UdpCallEngine? = null
    private var pendingAction: (() -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val granted = result[Manifest.permission.RECORD_AUDIO] == true
            if (granted) {
                pendingAction?.invoke()
            } else {
                callStatusText.text = "Bạn cần cấp quyền micro để gọi thoại"
            }
            pendingAction = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_call)

        effectChipGroup = findViewById(R.id.effectChipGroup)
        localIpText = findViewById(R.id.localIpText)
        ipInput = findViewById(R.id.ipInput)
        hostButton = findViewById(R.id.hostButton)
        callButton = findViewById(R.id.callButton)
        hangUpButton = findViewById(R.id.hangUpButton)
        callStatusText = findViewById(R.id.callStatusText)

        buildEffectChips()

        val ips = LocalIp.getLocalIpv4()
        localIpText.text = if (ips.isEmpty()) {
            "Không tìm thấy IP Wi-Fi/LAN của máy này"
        } else {
            "IP máy này: ${ips.joinToString(", ")} · cổng ${UdpCallEngine.PORT}"
        }

        hostButton.setOnClickListener { withMicPermission { startHost() } }
        callButton.setOnClickListener { withMicPermission { startCall() } }
        hangUpButton.setOnClickListener { hangUp() }
    }

    override fun onDestroy() {
        engine?.stop()
        engine = null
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
                    engine?.effect = effect
                }
            }
            effectChipGroup.addView(chip)
        }
    }

    private fun withMicPermission(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            action()
        } else {
            pendingAction = action
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    private fun startHost() {
        if (engine != null) return
        val e = UdpCallEngine(this).also { it.effect = selectedEffect }
        engine = e
        setCallControlsActive(true)
        callStatusText.text = "Đang chờ máy khác kết nối tới cổng ${UdpCallEngine.PORT}..."
        e.host()
    }

    private fun startCall() {
        if (engine != null) return
        val ip = ipInput.text.toString().trim()
        if (ip.isEmpty()) {
            callStatusText.text = "Nhập IP máy chủ trước đã"
            return
        }
        val e = UdpCallEngine(this).also { it.effect = selectedEffect }
        engine = e
        setCallControlsActive(true)
        callStatusText.text = "Đang gọi tới $ip:${UdpCallEngine.PORT}..."
        e.call(ip)
    }

    private fun hangUp() {
        engine?.stop()
        engine = null
        setCallControlsActive(false)
        callStatusText.text = "Đã kết thúc"
    }

    private fun setCallControlsActive(active: Boolean) {
        hostButton.isEnabled = !active
        callButton.isEnabled = !active
        ipInput.isEnabled = !active
        hangUpButton.visibility = if (active) View.VISIBLE else View.GONE
    }

    // Callback từ UdpCallEngine (chạy trên thread nền) → đưa về main thread
    override fun onStateChanged(state: UdpCallEngine.State) {
        runOnUiThread {
            if (engine == null) return@runOnUiThread
            when (state) {
                UdpCallEngine.State.IDLE -> callStatusText.text = "Đã kết thúc"
                UdpCallEngine.State.WAITING ->
                    callStatusText.text = "Đang chờ kết nối... · hiệu ứng: ${selectedEffect.label}"
                UdpCallEngine.State.CALLING ->
                    callStatusText.text = "Đang gọi... · hiệu ứng: ${selectedEffect.label}"
                UdpCallEngine.State.CONNECTED ->
                    callStatusText.text = "Đang trong cuộc gọi · hiệu ứng: ${selectedEffect.label}"
            }
        }
    }

    override fun onError(message: String) {
        runOnUiThread {
            callStatusText.text = message
            engine?.stop()
            engine = null
            setCallControlsActive(false)
        }
    }
}
