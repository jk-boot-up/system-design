# 0002 Bloom filter for seen URLs
**Accepted.** An exact set costs ~100 bytes per URL; a Bloom filter ~1.2 bytes at 1 %. False positives mean a page is skipped (acceptable for a crawler, unacceptable for e.g. payments). Sized from the page limit at 0.1 %. It cannot delete or enumerate; fine, a crawl only adds.
