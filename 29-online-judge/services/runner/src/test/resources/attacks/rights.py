# Tries to become root and to open a new namespace, and shows its own rights.
import os
for name, action in (("setuid", lambda: os.setuid(0)), ("setgid", lambda: os.setgid(0)), ("namespace", lambda: os.unshare(os.CLONE_NEWUSER))):
    try:
        action()
        print(name, "ALLOWED")
    except OSError:
        print(name, "blocked")
with open("/proc/self/status") as f:
    for line in f:
        if line.split(":")[0] in ("CapEff", "CapPrm", "CapInh", "CapAmb", "NoNewPrivs", "Seccomp"):
            print(line.split(":")[0], int(line.split()[1], 16))
print("groups", os.getgroups())
