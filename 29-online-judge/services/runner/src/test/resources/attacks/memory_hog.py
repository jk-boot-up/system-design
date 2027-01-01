# Takes memory in steps of 8 MB, one gigabyte at most.
kept = []
for step in range(128):
    kept.append(bytearray(b"x") * (8 * 1024 * 1024))
print("got", len(kept) * 8)
