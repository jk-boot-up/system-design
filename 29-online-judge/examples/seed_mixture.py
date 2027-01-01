import sys
n, k = map(int, sys.stdin.readline().split())
w, g = [], []
for line in sys.stdin:
    a, b = line.split()
    w.append(int(a)); g.append(round(float(b) * 10000))
weight = good = best = 0
for i in range(n):
    weight += w[i]; good += w[i] * g[i]
    if i >= k:
        weight -= w[i-k]; good -= w[i-k] * g[i-k]
    if i >= k - 1:
        best = max(best, good / 10000 / weight)
print(best)
