# 3. robots.txt semantics

Length: about 5 minutes (about 650 words). Checked against: [ADR 0005](../adr/0005-robots-semantics.md), `core/RobotsRules.java`, `fetch/RobotsCache.java`, `application.yml` (robots-ttl 1 h, user-agent `JKBootUpCrawler/0.1`), `tests/e2e/smoke.sh` (`/p13.html`).
Acronyms spelled out: RFC (Request for Comments), HTTP, URL.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Websites tell crawlers where not to go, in a file named robots dot t x t. Following it is not a law. It is good manners, and it is expected.

## Scene 2: The file (80 s)
**On screen:** INPUT, a robots file: `User-agent: *` / `Disallow: /private/` / `Allow: /private/public.html`. Then `User-agent: JKBootUpCrawler` / `Disallow: /p13.html`.
**Narration:** Here is a file. Groups of rules, each for a user agent. Disallow says do not fetch this path. Allow makes an exception. [pause] The crawler names itself, J K Boot Up Crawler. It follows the most specific group for its own name. If there is none, it follows the group for everyone.

## Scene 3: Which rule wins (90 s)
**On screen:** INPUT: path `/private/public.html`. Matching rules: `Disallow: /private/` (length 9), `Allow: /private/public.html` (length 20). RESULT: longest match wins → allowed. Tie → Allow. Wildcards `*` and end anchor `$`.
**Narration:** Two rules may match one path. The standard, R F C nine three zero nine, says the longest match wins. Here the Allow rule is longer, so the page is allowed. If two rules are equally long, Allow wins. Patterns can use a star for anything, and a dollar sign for the end of the path.

## Scene 4: When the file is broken (70 s)
**On screen:** table. 200 → apply rules. 404 or other 4xx → no restrictions. 5xx or unreachable → everything disallowed.
**Narration:** What if the file cannot be read? If the site says not found, there are no rules, and everything is allowed. But if the server fails, or does not answer, the crawler assumes the worst, and fetches nothing from that site until it can read the file.

## Scene 5: Crawl delay and caching (60 s)
**On screen:** `Crawl-delay: 5` raising the host's delay from 1 s to 5 s; cache 1 hour, 1 minute after a failure.
**Narration:** Many files carry a crawl delay line. It is not part of the standard, but it is common. The crawler uses the larger of its own delay and the file's. The rules are cached for one hour, or one minute after a failure.

## Scene 6: The proof (40 s)
**On screen:** `skipped: {robots: 1}`; `/p13.html` absent from the pages list.
**Narration:** In the end to end test, the file forbids one page, p thirteen. The crawl counts it as skipped for robots, and the page never appears in the list of fetched pages.

## Scene 7: Closing (15 s)
**Narration:** Read the rules, follow the longest match, and when unsure, do not fetch. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
