"""Minimal Chrome DevTools Protocol client (stdlib only).

cdp.py HOST:PORT list                 -> targets
cdp.py HOST:PORT eval FILE.js [MATCH] -> Runtime.evaluate (awaitPromise) in the page
                                        whose url contains MATCH (default view.html)
"""
import base64, json, os, socket, struct, sys, urllib.request


def targets(hp):
    return json.load(urllib.request.urlopen(f"http://{hp}/json/list", timeout=5))


class WS:
    def __init__(self, url):
        rest = url.split("://", 1)[1]
        hostport, path = rest.split("/", 1)
        host, port = hostport.split(":")
        self.s = socket.create_connection((host, int(port)), timeout=60)
        key = base64.b64encode(os.urandom(16)).decode()
        self.s.sendall((f"GET /{path} HTTP/1.1\r\nHost: {hostport}\r\nUpgrade: websocket\r\n"
                        f"Connection: Upgrade\r\nSec-WebSocket-Key: {key}\r\n"
                        "Sec-WebSocket-Version: 13\r\n\r\n").encode())
        buf = b""
        while b"\r\n\r\n" not in buf:
            buf += self.s.recv(4096)
        self.buf = buf.split(b"\r\n\r\n", 1)[1]
        self.id = 0

    def _read(self, n):
        while len(self.buf) < n:
            chunk = self.s.recv(65536)
            if not chunk:
                raise EOFError
            self.buf += chunk
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def send(self, obj):
        data = json.dumps(obj).encode()
        head = bytearray([0x81])
        n = len(data)
        if n < 126:
            head.append(0x80 | n)
        elif n < 65536:
            head.append(0x80 | 126); head += struct.pack(">H", n)
        else:
            head.append(0x80 | 127); head += struct.pack(">Q", n)
        mask = os.urandom(4)
        self.s.sendall(bytes(head) + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(data)))

    def recv(self):
        msg = b""
        while True:
            b0, b1 = self._read(2)
            n = b1 & 0x7F
            if n == 126:
                n = struct.unpack(">H", self._read(2))[0]
            elif n == 127:
                n = struct.unpack(">Q", self._read(8))[0]
            msg += self._read(n)
            if b0 & 0x80:
                return json.loads(msg)

    def call(self, method, **params):
        self.id += 1
        self.send({"id": self.id, "method": method, "params": params})
        while True:
            m = self.recv()
            if m.get("id") == self.id:
                return m


def main():
    hp, cmd = sys.argv[1], sys.argv[2]
    if cmd == "list":
        for t in targets(hp):
            print(t["type"], t["url"][:100])
        return
    src = open(sys.argv[3]).read()
    match = sys.argv[4] if len(sys.argv) > 4 else "view.html"
    t = next(t for t in targets(hp) if match in t["url"])
    ws = WS(t["webSocketDebuggerUrl"])
    r = ws.call("Runtime.evaluate", expression=src, awaitPromise=True, returnByValue=True)
    res = r.get("result", {})
    if "exceptionDetails" in res:
        print("EXCEPTION", json.dumps(res["exceptionDetails"], indent=1)[:3000])
    else:
        v = res.get("result", {}).get("value")
        print(v if isinstance(v, str) else json.dumps(v, indent=1))


if __name__ == "__main__":
    main()
