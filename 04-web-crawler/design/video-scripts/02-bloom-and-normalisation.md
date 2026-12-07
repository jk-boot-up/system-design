# 2. The Bloom filter and URL normalisation

Length: about 7 minutes (about 850 words). Checked against: [ADR 0002](../adr/0002-bloom-filter.md), `core/BloomFilter.java`, `core/UrlNormalizer.java`. Worked numbers are computed from the formulas in `BloomFilter`'s constructor.
Acronyms spelled out: URL, SHA (Secure Hash Algorithm), MiB.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A crawler must not fetch the same page twice. That sounds easy. It is two problems: knowing what you have seen, and knowing that two addresses are the same page.

## Scene 2: Many spellings, one page (100 s)
**On screen:** INPUT, five spellings: `HTTP://Example.COM:80/a/./b/../c?b=2&a=1#top`, `http://example.com/a/c?a=1&b=2`, `http://example.com/a/c?a=1&b=2&utm_source=mail`. RESULT: all become `http://example.com/a/c?a=1&b=2`.
**Narration:** Here is the input. Three spellings of one page. Capital letters in the scheme and host. A port eighty that is the default anyway. Dot segments, that go in and out of folders. A fragment after the hash. Query parameters in a different order. A tracking parameter. [pause] Here is the result. One standard form. The code lowercases the scheme and host, drops default ports, removes the fragment, resolves the dot segments, sorts the query parameters, and removes tracking parameters. Anything that is not H T T P or H T T P S, like mailto or javascript, is dropped.

## Scene 3: The memory problem (70 s)
**On screen:** INPUT: 1 billion URLs. Exact set: about 100 bytes each → 100 GB. Bloom filter: about 1.2 bytes each at 1 % → 1.2 GB.
**Narration:** Now, remembering. An exact set of addresses costs about one hundred bytes each. For a billion pages, that is one hundred gigabytes. A Bloom filter does it in about one point two bytes each, with a one percent error. About one point two gigabytes.

## Scene 4: How a Bloom filter works (110 s)
**On screen:** a row of bits. `add("http://example.com/a/c")` sets bits 3, 17, 29; `mightContain` checks the same three; a new URL hitting bits 3, 17, 40 → bit 40 is 0 → "definitely new".
**Narration:** A Bloom filter is a long row of bits, all zero. To add an address, compute several positions from it, and set those bits to one. To ask, compute the same positions. If any bit is zero, the address was never added. Certainly new. If all are one, it was probably added. [pause] So it has no false negatives. But it can have false positives: an address that looks seen, because other addresses set its bits. The crawler skips that page. For a crawler, that is an acceptable loss. For payments it would not be.

## Scene 5: Sizing it (100 s)
**On screen:** INPUT: page limit 10,000; false positive rate 0.1 %. Formulas: `bits = −n × ln(p) ÷ (ln 2)²`; `k = bits ÷ n × ln 2`. RESULT: 143,776 bits ≈ 18 KB; k = 10 hash positions; about 1.8 bytes per URL.
**Narration:** The size comes from a formula. Here is the input. Ten thousand pages, the largest crawl allowed, and a false positive rate of one in a thousand. [pause] Here is the result. About one hundred forty four thousand bits, which is eighteen kilobytes, with ten positions for each address. That is about one point eight bytes each. The ten positions come from one S H A two fifty six hash, split in two, and combined, a known trick that avoids ten separate hashes.

## Scene 6: Limits of the filter (50 s)
**On screen:** "cannot delete, cannot list".
**Narration:** A Bloom filter cannot forget, and cannot list what it holds. For a crawl, that does not matter. A crawl only adds.

## Scene 7: Closing (15 s)
**Narration:** First one standard form, then a tiny memory of what was seen. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
