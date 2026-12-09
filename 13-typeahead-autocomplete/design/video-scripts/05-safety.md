# 5. Safety: minimum score and the blocklist

Length: about 6 minutes (about 780 words). Checked against: [ADR 0006](../adr/0006-min-score-and-blocklist.md), [12 security](../12-security-design.md), `service/SnapshotService.java` (`isBlocked`), `store/QueryStore.java` (`streamEffective`), `application.yml` (`min-score: 3.0`, `admin-users`), tests `aQuerySearchedTooRarelyIsNeverSuggested`, `blockedTermsDisappearAfterTheNextRebuild`, `searchesAndAdminNeedTokensAndTheRightRole`.
Acronyms spelled out: API, ID (I D).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Autocomplete shows what some people typed to others. That can embarrass, hurt, or expose. Two rules keep it safe, and a third layer is still open.

## Scene 2: The risk (70 s)
**On screen:** examples of what could leak: a person's full name, a home address, a medical condition typed once; abusive phrases pushed by a few users.
**Narration:** Imagine someone types their own name and address in the search box, once. If the box then suggested it to others, that would be a leak. Or a small group repeats an abusive phrase, to make it appear for everyone. A suggestion box is a place where private typing becomes public, so it needs rules.

## Scene 3: Minimum popularity (110 s)
**On screen:** INPUT: query P "jane roe 12 elm street": searched once by one user → score 1.0. Query Q "new york": searched by 40 different users. Threshold `min-score = 3.0`, on the decayed score of deduplicated counts. RESULT: P never enters the trie; Q does.
**Narration:** The first rule is a minimum. A query is eligible only when its score is above three. Here is the input. One query, typed once, by one person. Its score is one. Another is typed by forty different people. [pause] The score counts each user once a minute, so one person repeating a phrase cannot reach the minimum quickly. And a score fades, so an old rare phrase falls below it again. The rare query never enters the trie. The common one does. The test checks that a query searched too rarely is never suggested.

## Scene 4: The blocklist (110 s)
**On screen:** `POST /api/v1/admin/blocked {"term":"badword"}` → `204`. Build time: a query is dropped if it contains a blocked term as a whole word or phrase: `" " + query + " "` contains `" badword "`. Effective on each node at its next rebuild.
**Narration:** The second rule is a blocklist. An administrator adds a term, and the answer is two zero four. [pause] At build time, each query is checked. It is dropped if it contains a blocked word or phrase, as whole words. The check pads the query with spaces, so a short blocked word does not remove innocent words that merely contain it. [pause] The blocklist is part of the data version. So every node changes within a rebuild interval, and caches revalidate. A blocked word is never suggested again. A test checks this, before and after a rebuild.

## Scene 5: Who may do what (50 s)
**On screen:** `POST /searches` needs a token. `/admin/*` needs an admin user → else `403`. `/suggest` is public.
**Narration:** Suggestions are public. Recording a search needs a token. The blocklist and the admin calls need an administrator. Anyone else gets four zero three.

## Scene 6: What is still open (60 s)
**On screen:** open: a classifier for harmful phrases; human review; per-region lists; distributed rate limiting; personal data detection.
**Narration:** Be honest about what is missing. A word list catches words, not meaning. The next layer is a classifier, with human review. Lists per region and language are needed too. And a shared rate limiter across nodes. These are listed as open.

## Scene 7: Closing (15 s)
**Narration:** Show only what many people typed, and remove what must not be shown. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
