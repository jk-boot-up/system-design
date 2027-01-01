# Tries to start 200 processes that only sleep. Bounded on purpose: it proves the limit, it is not meant to hurt anything.
import os, time
started = 0
for _ in range(200):
    try:
        child = os.fork()
    except OSError as refused:
        print("refused after", started, type(refused).__name__)
        break
    if child == 0:
        time.sleep(20)
        os._exit(0)
    started += 1
else:
    print("not refused", started)
