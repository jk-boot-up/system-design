"""The queue behind heavy.sh: places for heavy commands, given out in the order of asking, each with a time limit."""
import fcntl
import os
import signal
import subprocess
import sys
import tempfile
import time
from pathlib import Path

#        kind          pool       places it takes, minutes before it is stopped
KINDS = {"gradle":     ("gradle",  1, 15),
         "containers": ("docker",  1, 12),      # Testcontainers: two suites fit side by side
         "docker":     ("docker",  2, 25),      # image builds, compose stacks, load tests: alone, so that measurements mean something
         "browser":    ("browser", 1, 10)}
PLACES = {"gradle": 2, "docker": 2, "browser": 1}
DIR = Path(tempfile.gettempdir()) / "systemkit-queue"


def alive(pid):
    try:
        os.kill(pid, 0)
        return True
    except ProcessLookupError:
        return False
    except PermissionError:
        return True


def tickets():
    """Every living ticket, oldest first: (path, pid, kind, running). Tickets of processes that are gone are thrown away."""
    found = []
    for p in sorted(DIR.glob("*.ticket")):
        _, pid, kind = p.stem.split("-")
        if not alive(int(pid)):
            p.unlink(missing_ok=True)
            continue
        try:
            found.append((p, int(pid), kind, p.read_text().startswith("running")))
        except FileNotFoundError:            # it ended between the listing and the reading
            continue
    return found


def try_start(mine, kind):
    pool, weight, _ = KINDS[kind]
    with open(DIR / "lock", "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        same = [t for t in tickets() if KINDS[t[2]][0] == pool]
        used = sum(KINDS[t[2]][1] for t in same if t[3])
        first = next((t for t in same if not t[3]), None)
        if first and first[0] == mine and used + weight <= PLACES[pool]:
            mine.write_text("running since %s in %s: %s\n" % (time.strftime("%H:%M:%S"), os.getcwd(), " ".join(sys.argv[2:])))
            return True
    return False


def main():
    DIR.mkdir(exist_ok=True)
    if sys.argv[1:] == ["status"]:
        for p, pid, kind, running in tickets():
            try:
                print("%-10s %6d %s" % (kind, pid, p.read_text().strip()[:200]))
            except FileNotFoundError:
                continue
        return 0
    if len(sys.argv) < 3 or sys.argv[1] not in KINDS:
        print("usage: heavy.sh gradle|containers|docker|browser <command>, or heavy.sh status", file=sys.stderr)
        return 64
    kind = sys.argv[1]
    minutes = float(os.environ.get("HEAVY_MINUTES", KINDS[kind][2]))
    mine = DIR / ("%020d-%d-%s.ticket" % (time.time_ns(), os.getpid(), kind))
    mine.write_text("waiting in %s: %s\n" % (os.getcwd(), " ".join(sys.argv[2:])))
    child = None

    def stop(*_):
        if child and child.poll() is None:
            os.killpg(child.pid, signal.SIGTERM)
            try:
                child.wait(15)
            except subprocess.TimeoutExpired:
                os.killpg(child.pid, signal.SIGKILL)
        mine.unlink(missing_ok=True)
        os._exit(143)

    for s in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
        signal.signal(s, stop)
    parent = os.getppid()
    try:
        while not try_start(mine, kind):
            time.sleep(1)
            if os.getppid() != parent:       # whoever asked is gone: do not run work that nobody waits for
                return 143
        child = subprocess.Popen(sys.argv[2:], start_new_session=True)
        try:
            return child.wait(minutes * 60)
        except subprocess.TimeoutExpired:
            print("[heavy] stopped after %g minutes: %s. Find out why it hangs; HEAVY_MINUTES raises the limit." % (minutes, " ".join(sys.argv[2:])),
                  file=sys.stderr)
            os.killpg(child.pid, signal.SIGTERM)
            try:
                child.wait(15)
            except subprocess.TimeoutExpired:
                os.killpg(child.pid, signal.SIGKILL)
            return 124
    finally:
        mine.unlink(missing_ok=True)


sys.exit(main())
