#!/usr/bin/env python3
"""The car's adbd on 127.0.0.1:5555, for an emulator (its own adbd only talks through a pipe): speaks the device side of
ADB and runs each `shell:` through the host's adb, as root. `adb reverse tcp:5555 tcp:6555` puts it inside the emulator."""
import socket, struct, subprocess, sys, threading
CNXN, OPEN, OKAY, CLSE, WRTE = 0x4E584E43, 0x4E45504F, 0x59414B4F, 0x45534C43, 0x45545257
MAX = 4096

def serve(c):
    f = c.makefile("rb"); lock = threading.Lock()
    def send(cmd, a, b, d=b""):
        with lock: c.sendall(struct.pack("<6I", cmd, a, b, len(d), sum(d) & 0xFFFFFFFF, cmd ^ 0xFFFFFFFF) + d)
    acks = {}; n = [0]
    def run(their, dest):
        n[0] += 1; mine = n[0]; acks[mine] = threading.Semaphore(0); send(OKAY, mine, their)
        if dest.startswith("root:"): out = b"adbd is already running as root\n"
        elif dest.startswith("shell:"):
            try: out = subprocess.run(["adb", "shell", "-n", dest[6:]], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=60).stdout
            except subprocess.TimeoutExpired as e: out = e.stdout or b""
        else: out = b""
        for i in range(0, len(out), MAX):
            send(WRTE, mine, their, out[i:i + MAX])
            if not acks[mine].acquire(timeout=30): break
        send(CLSE, mine, their)
    try:
        while True:
            h = f.read(24)
            if len(h) < 24: return
            cmd, a, b, ln, _, _ = struct.unpack("<6I", h); d = f.read(ln)
            if cmd == CNXN: send(CNXN, 0x01000000, 256 * 1024, b"device::fake\0")
            elif cmd == OPEN: threading.Thread(target=run, args=(a, d.rstrip(b"\0").decode()), daemon=True).start()
            elif cmd == OKAY and b in acks: acks[b].release()
    except OSError: pass
    finally: c.close()

s = socket.create_server(("127.0.0.1", int(sys.argv[1])))
while True: threading.Thread(target=serve, args=(s.accept()[0],), daemon=True).start()
