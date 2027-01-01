# Counts the processes that belong to the submission's user. An empty cage has exactly this one.
import os
mine = 0
for pid in os.listdir("/proc"):
    if pid.isdigit():
        try:
            with open("/proc/" + pid + "/status") as f:
                if any(line.startswith("Uid:") and line.split()[1] == str(os.getuid()) for line in f):
                    mine += 1
        except OSError:
            pass
print(mine)
