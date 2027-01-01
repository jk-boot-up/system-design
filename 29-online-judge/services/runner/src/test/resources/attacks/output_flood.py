# Writes 64 MB, far more than any answer.
line = "a" * 65535 + "\n"
for _ in range(1024):
    print(line, end="")
