import sys
from collections import deque
data = list(map(int, sys.stdin.buffer.read().split()))
k, winds = data[1], data[2:]
high, low, start, best = deque(), deque(), 0, 0
for i, w in enumerate(winds):
    while high and winds[high[-1]] <= w: high.pop()
    while low and winds[low[-1]] >= w: low.pop()
    high.append(i); low.append(i)
    while winds[high[0]] - winds[low[0]] > k:
        start += 1
        if high[0] < start: high.popleft()
        if low[0] < start: low.popleft()
    best = max(best, i - start + 1)
print(best)
