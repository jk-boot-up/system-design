# 4. Safety: SSRF defence and fetch limits

Length: about 6 minutes (about 780 words). Checked against: [ADR 0003](../adr/0003-ssrf-defence.md), `fetch/UrlGuard.java`, `fetch/Fetcher.java`, `application.yml` (max-redirects 5, max-body-bytes 1 MiB, connect-timeout 3 s, request-timeout 10 s, allow-private-addresses false), [12 security](../12-security-design.md).
Acronyms spelled out: SSRF (server-side request forgery), DNS (Domain Name System), IP (Internet Protocol), HTML, MiB.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A crawler fetches whatever address it is given. If a stranger chooses the address, the crawler can be turned against its own network. This is called server side request forgery.

## Scene 2: The attack (80 s)
**On screen:** INPUT: seed `http://169.254.169.254/latest/meta-data/` (a cloud metadata address); also `http://localhost:8080/actuator`; also a public page that redirects to a private one. RESULT: without a guard, the crawler returns secrets from inside the network.
**Narration:** Here is the input. An attacker asks the crawler to fetch an address inside the cloud, like the metadata service, which holds credentials. Or the crawler's own local admin port. Or a normal looking page that redirects to one of these. [pause] Here is the result without a defence. The crawler fetches it, from inside the network, and shows the attacker the answer.

## Scene 3: Layer one, the guard (100 s)
**On screen:** code path: resolve host → every address checked → refuse: any local, loopback, link local, site local (private), multicast, unique local IPv6 `fc00::/7`. Repeated on each of up to 5 redirects.
**Narration:** The first layer is in the code. Before connecting, the guard turns the host name into all its addresses. If any of them is loopback, private, link local, multicast, or in the private part of the I P version six space, the fetch is refused. [pause] The check runs again on every redirect. A public page cannot send the crawler inward. And at most five redirects are followed, by the crawler itself, one at a time.

## Scene 4: The gap, and layer two (90 s)
**On screen:** timeline: guard resolves `evil.example` → public address; attacker's DNS changes the answer; connect resolves again → `10.0.0.5`. Fix: network policy allowing only ports 80 and 443 to non private ranges.
**Narration:** The guard has a gap. It checks the name, and then the connection looks the name up again. In between, a hostile D N S server can change the answer. That is called D N S rebinding. [pause] So there is a second layer, outside the code. In the cluster, a network policy only allows traffic to the internet, on ports eighty and four forty three. Even if the code is fooled, the network says no.

## Scene 5: Limits on every fetch (70 s)
**On screen:** limits: connect 3 s; request 10 s; body 1 MiB; HTML only; redirects 5; crawls 4 at once.
**Narration:** Safety is also about size and time. A connection must open within three seconds. A request must finish in ten. A body is cut at one mebibyte. Only H T M L is accepted. Five redirects at most. And only four crawls may run at once, so no one can use all the workers.

## Scene 6: Honest about the demo (40 s)
**On screen:** `allow-private-addresses: false` in production; `true` in the compose demo.
**Narration:** One more honest note. The compose demo turns the guard off, on purpose, so the crawler can reach the test site, which is on a private address. The guard itself is covered by its own unit tests.

## Scene 7: Closing (15 s)
**Narration:** Check every address, again on every redirect, and let the network back up the code. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
