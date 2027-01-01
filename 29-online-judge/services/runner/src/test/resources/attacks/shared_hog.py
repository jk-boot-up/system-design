# Four children take 40 MB each: every one stays below the limit, together they do not.
import os, time
for _ in range(4):
    if os.fork() == 0:
        mine = bytearray(b"x") * (40 * 1024 * 1024)
        time.sleep(3)
        print("kept", len(mine), flush=True)
        os._exit(0)
for _ in range(4):
    os.wait()
