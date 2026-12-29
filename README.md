# Voice Changer (Android · Kotlin)

App Android native đổi giọng theo thời gian thực, gồm 2 chế độ:

1. **Nghe thử (Giai đoạn 1):** `Micro → VoiceEffectProcessor → loa/tai nghe`
2. **Gọi thoại VoIP qua Wi-Fi/LAN (Giai đoạn 2):** hai máy cùng mạng gọi nhau,
   âm thanh được đổi giọng **trước khi gửi đi** (không cần server, dùng UDP cổng 50005).

> ⚠️ **Android không cho phép app bên thứ ba can thiệp âm thanh cuộc gọi di động (SIM).**
> Không có API công khai nào để chèn hiệu ứng vào luồng gửi đi của cuộc gọi thường.
> Vì vậy "đổi giọng khi gọi" = gọi thoại qua Internet (VoIP) trong app — toàn bộ âm thanh
> do app thu/phát nên áp hiệu ứng được.

## Tính năng

| Hiệu ứng | Cách hoạt động |
|---|---|
| Bình thường | Pass-through |
| Sóc chuột | Pitch +~7 semitone (granular pitch shifter) |
| Trầm | Pitch ~-5 semitone |
| Robot | Ring modulation 85 Hz |
| Vang | Delay 280 ms + hồi tiếp |
| Radio | Band-pass 600 Hz–2.6 kHz + soft clip |
| Người ngoài hành tinh | Pitch +5 semitone + ring modulation 42 Hz |

Toàn bộ DSP viết tay bằng Kotlin, **không cần thư viện ngoài**, độ trễ ~64 ms.

## Cấu trúc mã nguồn

```
app/src/main/java/com/example/voicechanger/
├── MainActivity.kt                  # Màn hình chính: nghe thử + nút vào gọi thoại
├── CallActivity.kt                  # Màn hình gọi thoại (chọn hiệu ứng, nhập IP, chờ/gọi)
├── audio/
│   ├── VoiceEffect.kt               # enum các hiệu ứng
│   ├── VoiceEffectProcessor.kt      # DSP: pitch shifter, echo, ring mod, radio
│   └── VoiceChangerEngine.kt        # vòng lặp AudioRecord → Processor → AudioTrack
└── call/
    ├── UdpCallEngine.kt             # VoIP UDP: handshake HELLO, gửi/nhận PCM, jitter buffer
    └── LocalIp.kt                   # lấy IP IPv4 của máy
```

## Chạy thử

1. Mở thư mục này bằng **Android Studio** (hỗ trợ AGP 8.5 / JDK 17, compileSdk 34).
2. Cài app lên **2 máy Android cùng mạng Wi-Fi/LAN** (hoặc 1 máy thật + 1 emulator
   nếu emulator truy cập được mạng LAN; cách chắc chắn nhất là 2 máy thật).
3. **Chế độ nghe thử:** cắm tai nghe → chọn hiệu ứng → «Bắt đầu nói thử».
4. **Chế độ gọi thoại:**
   - Máy A (chủ): mở «Gọi thoại đổi giọng» → bấm **«Nghe (chờ)»** → đọc IP hiển thị trên màn hình.
   - Máy B: nhập IP máy A → chọn hiệu ứng → bấm **«Gọi»**.
   - Khi cả hai hiện "Đang trong cuộc gọi" là nói chuyện được. Bấm «Kết thúc» để thoát.

Lưu ý:
- Cả hai chiều đều được đổi giọng: máy nào chọn hiệu ứng nào thì giọng gửi từ máy đó bị đổi theo hiệu ứng đó.
- Nếu không kết nối được: kiểm tra 2 máy cùng Wi-Fi (một số mạng có "AP isolation" chặn thiết bị nói chuyện với nhau), tắt firewall, hoặc thử mở lại app.
- Chất lượng: PCM 16-bit 16 kHz mono, 20 ms/gói, jitter buffer 8 gói — đủ tốt cho demo trong LAN.

## Hướng phát triển tiếp

- **WebRTC** để gọi qua Internet thật (xuyên NAT, cần signaling server Node.js + STUN/TURN).
- Nén Opus thay PCM để giảm băng thông.
- Thêm tùy chỉnh tham số hiệu ứng (cao độ, vang, tốc độ).
