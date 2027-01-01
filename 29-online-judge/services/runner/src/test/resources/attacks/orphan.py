# Leaves a process behind in a session of its own, and ends. The next submission must not find it.
import os, time
if os.fork() == 0:
    os.setsid()
    if os.fork() == 0:
        time.sleep(60)
    os._exit(0)
print("left something behind")
