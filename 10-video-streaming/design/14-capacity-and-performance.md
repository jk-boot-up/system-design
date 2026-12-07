# 14 Capacity and performance
**Not load-tested**; the numbers are arithmetic. Verified: the whole pipeline with the real encoder on the compose stack (smoke test): 720p source → 240p–720p ladder, edge MISS then HIT.
Storage per hour of source: the ladder sums to ~ (400+800+1400+2800+5000) kbit/s + audio ≈ 10.9 Mbit/s ≈ 4.9 GB/hour for a 1080p source (less for smaller sources). 10 k hours/day uploaded ≈ 49 TB/day: needs tiering (open) and retention rules.
Encode throughput: one modern 8-core node encodes roughly real time for a full ladder (preset `veryfast`); 10 k hours/day ≈ 417 hours of video per hour ≈ 420 worker nodes. This is why workers scale separately from API nodes and why per-title encoding and hardware encoders are the first optimisations.
Egress: 1 M viewers × 2.5 Mbit/s = 2.5 Tbit/s. Only a CDN carries that; with a 95 % hit ratio the origin sees 125 Gbit/s. Segment size 6 s ≈ 1.9 MB at 2.5 Mbit/s; origin request rate at 5 % miss ≈ 8 k/s.
