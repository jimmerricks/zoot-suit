"""prof.py HOST:PORT SECONDS : CPU profiles of the reader page's main thread and its
workers (pdf.js) for SECONDS, then the top functions by self time in each. Attach early
(right after launch) to see a load."""
import collections, sys, time
from cdp import WS, targets

hp, secs = sys.argv[1], float(sys.argv[2])
t = next(t for t in targets(hp) if "view.html" in t["url"])
ws = WS(t["webSocketDebuggerUrl"])
events = []


def call(method, session=None, **params):
    ws.id += 1
    msg = {"id": ws.id, "method": method, "params": params}
    if session:
        msg["sessionId"] = session
    ws.send(msg)
    while True:
        m = ws.recv()
        if m.get("id") == ws.id:
            return m
        events.append(m)


def start_profiler(session=None):
    call("Profiler.enable", session)
    call("Profiler.setSamplingInterval", session, interval=1000)
    call("Profiler.start", session)


# Workers (also those inside the PDF iframe) attach as child sessions
call("Target.setAutoAttach", autoAttach=True, waitForDebuggerOnStart=False, flatten=True)
start_profiler()
sessions = {}


def take_attached():
    while events:
        m = events.pop(0)
        if m.get("method") == "Target.attachedToTarget":
            info = m["params"]["targetInfo"]
            sessions[m["params"]["sessionId"]] = info["type"] + " " + info["url"].rsplit("/", 1)[-1]
            start_profiler(m["params"]["sessionId"])


take_attached()
start = call("Runtime.evaluate", expression="performance.now()", returnByValue=True)["result"]["result"]["value"]
# Workers created later attach while we wait
end = time.time() + secs
while time.time() < end:
    ws.s.settimeout(max(0.05, end - time.time()))
    try:
        events.append(ws.recv())
    except (TimeoutError, OSError):
        pass
    take_attached()
ws.s.settimeout(60)
profiles = [("main", call("Profiler.stop")["result"]["profile"])]
for sid, name in sessions.items():
    r = call("Profiler.stop", sid)
    if "result" in r:
        profiles.append((name, r["result"]["profile"]))



def report(name, p):
  nodes = {n["id"]: n for n in p["nodes"]}
  self_us = collections.Counter()
  deltas = p["timeDeltas"]
  for sid, dt in zip(p["samples"], deltas[1:] + [0]):
      cf = nodes[sid]["callFrame"]
      url = cf["url"].rsplit("/", 1)[-1]
      self_us[f'{cf["functionName"] or "(anon)"} {url}:{cf["lineNumber"]}'] += dt
  total = sum(self_us.values())
  print(f"== {name}: {total/1000:.0f}ms sampled")
  for k, v in self_us.most_common(25):
      print(f"{v/1000:8.0f}ms  {k}")


print(f"page t={start:.0f}ms when attached")
for name, p in profiles:
    report(name, p)
