import argparse
import platform
import re
import socket
import subprocess
import sys
import time


DEFAULT_PORT = 27183


def detect_usb_tethering_gateway() -> str | None:
    """Auto-detect the phone's IP (Default Gateway of USB RNDIS/NCM adapter) on Windows/Linux/macOS."""
    system = platform.system()
    try:
        if system == "Windows":
            out = subprocess.check_output(
                ["ipconfig"], encoding="utf-8", errors="ignore"
            )
            blocks = re.split(r"\r?\n(?=[^\s])", out)
            usb_keywords = ("rndis", "usb", "android", "remote ndis", "ncm", "mobile")
            candidates = []
            for block in blocks:
                lower = block.lower()
                gw_match = re.search(
                    r"Default Gateway[\s\.:]+(\d+\.\d+\.\d+\.\d+)", block
                )
                if not gw_match:
                    continue
                gw_ip = gw_match.group(1)
                if any(kw in lower for kw in usb_keywords):
                    return gw_ip
                if gw_ip.startswith(("192.168.42.", "192.168.43.", "172.20.10.")):
                    candidates.append(gw_ip)
            if candidates:
                return candidates[0]

        elif system == "Linux":
            out = subprocess.check_output(
                ["ip", "route", "show"], encoding="utf-8", errors="ignore"
            )
            for line in out.splitlines():
                if any(iface in line for iface in ("usb0", "rndis0", "enp", "eth")):
                    m = re.search(r"default via (\d+\.\d+\.\d+\.\d+)", line)
                    if m and ("usb" in line or "rndis" in line):
                        return m.group(1)

        elif system == "Darwin":
            out = subprocess.check_output(
                ["netstat", "-rn", "-f", "inet"], encoding="utf-8", errors="ignore"
            )
            for line in out.splitlines():
                if "default" in line and ("en" in line):
                    parts = line.split()
                    if len(parts) >= 2 and re.match(r"\d+\.\d+\.\d+\.\d+", parts[1]):
                        if parts[1].startswith(("192.168.", "172.20.")):
                            return parts[1]
    except Exception:
        pass
    return None


def run_ffplay_mode(host: str, port: int) -> None:
    cmd = [
        "ffplay",
        "-fflags", "nobuffer",
        "-flags", "low_delay",
        "-framedrop",
        "-probesize", "32",
        "-analyzeduration", "0",
        "-sync", "ext",
        "-window_title", f"Android USB Screen ({host})",
        "-f", "h264",
        f"tcp://{host}:{port}",
    ]
    print(f"[INFO] Running: {' '.join(cmd)}")
    subprocess.run(cmd, check=False)


def run_pyav_pygame(host: str, port: int) -> None:
    try:
        import av
        import pygame
    except ImportError as e:
        print(f"[ERROR] Thiếu thư viện: {e}")
        print("Hãy chạy: pip install -r requirements.txt")
        sys.exit(1)

    print(f"[INFO] Đang kết nối tới {host}:{port} ...")
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 131072)
    sock.settimeout(5.0)

    try:
        sock.connect((host, port))
    except OSError as e:
        print(f"[ERROR] Không thể kết nối tới {host}:{port}: {e}")
        print("Kiểm tra lại:")
        print("  1. Đã bật 'Chia sẻ kết nối qua USB (USB Tethering)' trên điện thoại chưa?")
        print("  2. Đã bấm 'Bắt đầu chia sẻ' trên app Android chưa?")
        sys.exit(1)

    sock.settimeout(None)
    print("[INFO] Đã kết nối! Đang chờ luồng video H.264...")

    codec = av.CodecContext.create("h264", "r")
    codec.flags |= av.codec.context.Flags.LOW_DELAY
    codec.thread_type = "SLICE"

    pygame.init()
    pygame.display.set_caption(f"Android USB Screen - {host}")
    screen = pygame.display.set_mode((540, 960), pygame.RESIZABLE)

    frame_count = 0
    fps_timer = time.perf_counter()
    running = True

    try:
        while running:
            for event in pygame.event.get():
                if event.type == pygame.QUIT:
                    running = False
                elif event.type == pygame.VIDEORESIZE:
                    screen = pygame.display.set_mode(event.size, pygame.RESIZABLE)
                elif event.type == pygame.KEYDOWN and event.key == pygame.K_ESCAPE:
                    running = False

            data = sock.recv(65536)
            if not data:
                print("[INFO] Điện thoại đã ngắt kết nối.")
                break

            packets = codec.parse(data)
            for packet in packets:
                frames = codec.decode(packet)
                for frame in frames:
                    img = frame.to_ndarray(format="rgb24")
                    h, w, _ = img.shape
                    surf = pygame.image.frombuffer(img.tobytes(), (w, h), "RGB")

                    win_w, win_h = screen.get_size()
                    scale = min(win_w / w, win_h / h)
                    new_w = max(1, int(w * scale))
                    new_h = max(1, int(h * scale))
                    scaled = pygame.transform.smoothscale(surf, (new_w, new_h))

                    screen.fill((12, 12, 14))
                    x = (win_w - new_w) // 2
                    y = (win_h - new_h) // 2
                    screen.blit(scaled, (x, y))
                    pygame.display.flip()

                    frame_count += 1
                    now = time.perf_counter()
                    if now - fps_timer >= 1.0:
                        current_fps = frame_count / (now - fps_timer)
                        pygame.display.set_caption(
                            f"Android USB Screen ({w}x{h}) - {current_fps:.1f} FPS"
                        )
                        frame_count = 0
                        fps_timer = now
    except KeyboardInterrupt:
        pass
    finally:
        sock.close()
        pygame.quit()


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Low-latency Android USB Screen Receiver (No ADB required)"
    )
    parser.add_argument(
        "--host",
        type=str,
        default=None,
        help="IP của điện thoại (tự động dò qua USB Tethering nếu bỏ trống)",
    )
    parser.add_argument(
        "--port",
        type=int,
        default=DEFAULT_PORT,
        help=f"Cổng TCP (mặc định: {DEFAULT_PORT})",
    )
    parser.add_argument(
        "--ffplay",
        action="store_true",
        help="Dùng ffplay thay vì PyAV + Pygame",
    )
    args = parser.parse_args()

    host = args.host or detect_usb_tethering_gateway()
    if not host:
        print("[WARN] Không tự động tìm thấy IP USB Tethering.")
        host = input("Nhập IP hiển thị trên app điện thoại (vd 192.168.42.129): ").strip()
        if not host:
            sys.exit(1)

    if args.ffplay:
        run_ffplay_mode(host, args.port)
    else:
        run_pyav_pygame(host, args.port)


if __name__ == "__main__":
    main()
