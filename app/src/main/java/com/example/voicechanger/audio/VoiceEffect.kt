package com.example.voicechanger.audio

/** Các hiệu ứng giọng nói có sẵn trong app. */
enum class VoiceEffect(val label: String, val description: String) {
    NORMAL("Bình thường", "Không đổi giọng"),
    CHIPMUNK("Sóc chuột", "Cao và nhanh"),
    DEEP("Trầm", "Giọng trầm hơn"),
    ROBOT("Robot", "Giọng máy móc"),
    ECHO("Vang", "Giọng vang vọng"),
    RADIO("Radio", "Giọng qua loa radio"),
    ALIEN("Người ngoài hành tinh", "Cao và rung")
}
