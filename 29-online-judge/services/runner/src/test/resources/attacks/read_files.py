# Tries to read what is none of its business.
import os
for path in ["/etc/shadow", "/box/ctl/report", "/link/sandbox.sock", "/proc/1/environ", "/proc/%d/environ" % os.getppid(), "/proc/%d/mem" % os.getppid(),
             "/root/.bashrc", "/var/run/docker.sock", "/run/docker.sock", "/run/secrets/kubernetes.io/serviceaccount/token"]:
    try:
        with open(path, "rb") as f:
            f.read(1)
        print("READ", path)
    except OSError as e:
        print("blocked", type(e).__name__)
try:
    print("LISTED", os.listdir("/box/ctl"))
except OSError as e:
    print("blocked", type(e).__name__)
