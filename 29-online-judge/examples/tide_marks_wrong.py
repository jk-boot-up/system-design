# Forgets that an equal level paints no new line.
import sys
levels = list(map(int, sys.stdin.read().split()))[1:]
top, lines, last = None, 0, 0
for day, level in enumerate(levels, 1):
    if top is None or level >= top:
        top, lines, last = level, lines + 1, day
print(lines, last)
