# 1. The frontier: per-host queues and a ready-time heap

Length: about 7 minutes (about 850 words). Checked against: [ADR 0001](../adr/0001-frontier-per-host-queues.md), `core/Frontier.java`, `application.yml` (politeness-delay 1 s, max-queued-per-host 5,000), [14 capacity](../14-capacity-and-performance.md).
Acronyms spelled out: FIFO (first in, first out), URL.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. The frontier decides which page comes next. A good frontier keeps the crawler fast and keeps websites happy.

## Scene 2: Why a plain queue fails (70 s)
**On screen:** one FIFO queue with `a.com/1 a.com/2 a.com/3 a.com/4 b.com/1`; arrows show four requests to a.com in a row.
**Narration:** Use one first in, first out queue, and see what happens. A page of links on one site adds fifty links to the same host. The workers take them one after another, and hit that site fifty times in a second. That is rude, and it gets crawlers blocked.

## Scene 3: A queue for every host (90 s)
**On screen:** INPUT: URLs `a.com/1`, `a.com/2`, `b.com/1`, `c.com/1`. RESULT: three queues, `a.com: [1, 2]`, `b.com: [1]`, `c.com: [1]`. Rule: "one request at a time per host".
**Narration:** The first idea: one queue for each host. Here is the input, four addresses on three hosts. [pause] Here is the result. Three queues. Inside a host, pages go in order. And a host is leased to one worker at a time, so nobody ever makes two requests to the same site together.

## Scene 4: The ready time (100 s)
**On screen:** a heap of hosts ordered by `readyAt`. INPUT: delay 1 s; a.com fetched at t = 0 → `readyAt = 1.0 s`. RESULT: at t = 0.3 s, `next()` skips a.com and serves b.com.
**Narration:** The second idea: each host has a ready time, the earliest moment it may be contacted again. After a fetch, the ready time is now plus the delay. The default delay is one second. [pause] The hosts sit in a heap, ordered by ready time. Asking for the next page looks at the top of the heap. If its time has not come, nothing is ready. If it has, that host is taken. No scanning. The cost grows with the logarithm of the number of hosts.

## Scene 5: The delay is respected (60 s)
**On screen:** test result: delay 150 ms; smallest gap between requests to one host: at least 140 ms.
**Narration:** The test uses a synthetic site with a delay of one hundred fifty milliseconds. The gap between two requests to the same host was never less than one hundred forty milliseconds. A little jitter in the test, but the delay holds, however many workers there are.

## Scene 6: Guard against traps (70 s)
**On screen:** a page generating endless links `/calendar?day=1`, `/calendar?day=2`…; cap: 5,000 queued per host; depth limit; page limit.
**Narration:** Some sites generate endless links, like a calendar with a next day link forever. Three limits stop a crawl getting lost. At most five thousand waiting pages for one host. A maximum depth. And a maximum number of pages.

## Scene 7: What is not here (50 s)
**On screen:** greyed box "priority front queues".
**Narration:** This is breadth first. Real search engines add priority queues in front, so important pages are fetched first. That is left out. A bounded crawl does not need it.

## Scene 8: Closing (15 s)
**Narration:** A queue per host, and a clock per host. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
