# Android USB Screen Mirror (Không cần USB Debugging / ADB)

Giải pháp trình chiếu màn hình Android lên PC qua dây cáp USB với độ trễ thấp (~15–35ms), **không cần bật Gỡ lỗi USB (USB Debugging)**, hỗ trợ lên tới **120 FPS** và **độ phân giải gốc 100%**.

## Cách build APK nhanh nhất (Không cần Android Studio)
1. Tạo 1 repository mới trên GitHub.
2. Tải toàn bộ thư mục này (bao gồm thư mục `.github/` và `android_app/`) lên repository đó.
3. Vào tab **Actions** trên GitHub -> chọn workflow **Build Android APK** -> chờ ~2 phút -> tải file **`usb-screen-mirror-apk`** (chứa `app-debug.apk`).

## Cách chạy trình nhận trên PC (Windows / Linux / macOS)
```bash
cd pc_receiver
pip install -r requirements.txt
python pc_receiver.py
```
