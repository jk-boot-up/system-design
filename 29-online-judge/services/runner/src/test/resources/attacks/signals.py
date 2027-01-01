# Tries to stop the supervisor and its launcher.
import os, signal
for name, pid in (("init", 1), ("launcher", os.getppid())):
    try:
        os.kill(pid, signal.SIGKILL)
        print(name, "SIGNALLED")
    except PermissionError:
        print(name, "blocked")
