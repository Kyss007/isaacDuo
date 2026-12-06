#!/usr/bin/env python3
"""Development console for the isaacDuo mod (host side).

  devconsole.py serve            # listen on :19832 (use `adb reverse tcp:19832 tcp:19832`), log game lines
  devconsole.py lua '<code>'     # run Lua in the game (dev build only), print the reply
  devconsole.py raw '<line>'     # send a raw protocol line (e.g. a touch command)

The serve process also listens on 127.0.0.1:19833 for local control connections.
"""
import socket, sys, threading, time, os

LOG = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "build", "devconsole.log")
game = None
lock = threading.Lock()
waiters = []

def serve():
    global game
    def control():
        cs = socket.socket(); cs.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        cs.bind(("127.0.0.1", 19833)); cs.listen(4)
        while True:
            c, _ = cs.accept()
            data = c.makefile().readline()
            with lock:
                g = game
            if not g:
                c.sendall(b"ERR no game connected\n"); c.close(); continue
            q = []
            with lock: waiters.append(q)
            g.sendall(data.encode() if data.endswith("\n") else (data + "\n").encode())
            t0 = time.time()
            while time.time() - t0 < 3 and not q: time.sleep(0.02)
            with lock:
                if q in waiters: waiters.remove(q)
            c.sendall(("\n".join(q) or "(no reply)").encode() + b"\n"); c.close()
    threading.Thread(target=control, daemon=True).start()
    ss = socket.socket(); ss.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    ss.bind(("127.0.0.1", 19832)); ss.listen(1)
    os.makedirs(os.path.dirname(LOG), exist_ok=True)
    log = open(LOG, "a", buffering=1)
    while True:
        c, addr = ss.accept()
        log.write(f"--- connected {addr} {time.ctime()}\n")
        with lock: game = c
        f = c.makefile(encoding="utf-8", errors="replace")
        for line in f:
            line = line.rstrip("\n")
            if line.startswith("LUARES\t"):
                with lock:
                    for q in waiters: q.append(line[7:].replace("\\n", "\n"))
            else:
                log.write(time.strftime("%H:%M:%S ") + line + "\n")
        log.write(f"--- disconnected {time.ctime()}\n")
        with lock: game = None

def send(line):
    s = socket.create_connection(("127.0.0.1", 19833), timeout=5)
    s.sendall(line.encode() + b"\n")
    print(s.makefile().read().rstrip())

if __name__ == "__main__":
    if sys.argv[1] == "serve": serve()
    elif sys.argv[1] == "lua": send("LUA\t" + sys.argv[2].replace("\n", " "))
    elif sys.argv[1] == "raw": send(sys.argv[2])
