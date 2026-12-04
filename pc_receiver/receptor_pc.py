import os
import re
from http.server import HTTPServer, BaseHTTPRequestHandler
from urllib.parse import unquote

# Carpeta destino en tu disco D: (nunca usa C:)
DEST_DIR = r"D:\RecibidosAlice"
PORT = 8787
# Debe coincidir con el campo "Token secreto" en la pestaña API de tu app Android
TOKEN = "ALICE_PC_2026"

os.makedirs(DEST_DIR, exist_ok=True)


def safe_segment(name: str) -> str:
    cleaned = re.sub(r'[<>:"/\\|?*]', "_", (name or "").strip())
    return cleaned.strip(".")


class UploadHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.end_headers()
        self.wfile.write(b"Alice Tailscale PC Receiver OK")

    def do_POST(self):
        if self.headers.get("X-Token") != TOKEN:
            self.send_response(403)
            self.end_headers()
            self.wfile.write(b"Token invalido")
            return

        raw_name = unquote(self.headers.get("X-Filename", "archivo_recibido.bin"))
        filename = safe_segment(os.path.basename(raw_name)) or "archivo_recibido.bin"
        raw_sub = unquote(self.headers.get("X-Subfolder", "")).strip()
        subfolder = safe_segment(raw_sub)

        target_dir = os.path.join(DEST_DIR, subfolder) if subfolder else DEST_DIR
        os.makedirs(target_dir, exist_ok=True)
        dest_path = os.path.join(target_dir, filename)

        length = int(self.headers.get("Content-Length", "0"))
        remaining = length
        received = 0

        with open(dest_path, "wb") as f:
            while remaining > 0:
                chunk = self.rfile.read(min(262144, remaining))  # 256 KB streaming chunks
                if not chunk:
                    break
                f.write(chunk)
                received += len(chunk)
                remaining -= len(chunk)

        mb = received / (1024 * 1024)
        print(f"[OK] Recibido: {dest_path} ({mb:.2f} MB)")
        self.send_response(200)
        self.end_headers()
        self.wfile.write(f"Guardado en {dest_path} ({mb:.2f} MB)".encode("utf-8"))


if __name__ == "__main__":
    print(f"Receptor de Alice activo en puerto {PORT} -> {DEST_DIR}")
    print(f"Token configurado: {TOKEN}")
    print("Presiona Ctrl+C para detener.")
    HTTPServer(("0.0.0.0", PORT), UploadHandler).serve_forever()
