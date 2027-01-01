# Walks over the file system and reports every folder in which it can really create a file.
import os
found = []
for folder, inside, _ in os.walk("/", onerror=lambda e: None):
    if folder == "/":
        inside[:] = [d for d in inside if d not in ("proc", "sys")]
    try:
        name = os.path.join(folder, "mark-of-a-submission")
        os.close(os.open(name, os.O_CREAT | os.O_WRONLY))
        os.unlink(name)
        found.append(folder)
    except OSError:
        pass
print("writable:", " ".join(found) if found else "nothing")
