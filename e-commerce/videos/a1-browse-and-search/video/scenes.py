"""A1 · Browse and search. Sources: walkthrough scenario `browse`, CatalogService, RedisProductCache, real answers from the stack."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture, capture_json, code, console, outro, poster, step, video  # noqa: E402

CAT = "catalog-service/src/main/java/com/jkbootup/ecommerce/catalog/"
s = capture_json("search-summary.json")
product = capture_json("product.json")

_poster, _cfg = poster(
    "Browse and Search",
    "Most visitors never buy anything. [[slnc 300]] They look at products and they search. [[slnc 400]] So the shop is "
    "built to answer those reads fast and cheaply, without ever touching the database for the same product twice in a row.",
    [("BROWSE", "text"), ("AND SEARCH", "accent")], "Cached product pages, search from a read model",
    ("every read hits the database", "slow, and falls over at scale"), ("cache + read model", "the database rests"),
    sub="This video shows how product pages and searches are answered.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["Ada opens the page of Trail Runner 2.", "Then she searches for trail shoes,", "filtered to the brand Acme.", "",
             "Budgets (p99): product page 150 ms, search 300 ms."],
            "Here is the scenario. [[slnc 400]] Ada opens the page of the Trail Runner 2. [[slnc 300]] Then she searches for "
            "trail shoes, filtered to the brand Acme. [[slnc 400]] Each answer has a budget: one hundred and fifty milliseconds "
            "for a product page, and three hundred for a search, for ninety nine requests out of a hundred."),
    bullets("03-words", "The Words",
            ["Cache-aside: look in the cache, else load and store", "TTL: how long an entry lives",
             "Jitter: a little randomness, so entries do not expire together",
             "Read model: data copied and shaped for one kind of query", "Facet: a count per filter value"],
            "The words. [[slnc 400]] Cache aside: look in the cache first; on a miss, load from the database and store the "
            "result. [[slnc 400]] Time to live is how long an entry lives. [[slnc 300]] Jitter adds a little randomness, so "
            "entries written together do not all expire together. [[slnc 400]] A read model is data copied and shaped for one "
            "kind of query. [[slnc 300]] And a facet is a count per filter value, like forty three products by Acme."),
    acronyms("04-acronyms", "API", "TTL", "p99", "ms", "SQL"),
    step("05-step-1", "Step 1: The Edge May Answer Alone", 1,
         "Step one. [[slnc 300]] Ada opens a product page. [[slnc 300]] The N G I N X edge keeps a short cache of public "
         "answers, so a popular product is often served without reaching any service at all."),
    console("06-real-cache", "The Edge Cache, Captured",
            "THE REQUEST\n  GET /api/v1/products/%s\n"
            "THE ANSWER: 200 OK\n  Cache-Control: max-age=60, public\n  X-Cache: MISS     (first time)\n"
            "THE SAME REQUEST AGAIN\n  X-Cache: HIT      (served by the edge)" % product["id"],
            "This is real. [[slnc 300]] The first request for the product is a miss at the edge. [[slnc 300]] The answer may "
            "be kept for sixty seconds. [[slnc 300]] The same request again is a hit: the edge answered it alone."),
    step("07-step-2", "Step 2: Redis First", 2,
         "Step two. [[slnc 300]] On a miss, the storefront asks the A P I. [[slnc 300]] The catalog service looks in Redis "
         "first. [[slnc 300]] A cache hit never touches PostgreSQL."),
    step("08-step-3", "Step 3: On a Miss, PostgreSQL, Then Store", 3,
         "Step three. [[slnc 300]] On a cache miss, the catalog service reads PostgreSQL and stores the product in Redis for "
         "about ten minutes."),
    code("09-code-load", "CatalogService.product: Cache-Aside, Loaded Once", CAT + "application/CatalogService.java", 73, 85,
         "Here is the code. [[slnc 300]] Look in the cache. [[slnc 300]] On a miss, load the product through loads dot load, "
         "which lets only one request per product go to the database while the others wait for its result. [[slnc 400]] "
         "If a staff edit committed in the meantime, the fresh copy is not cached, so a stale product is never stored.",
         must_contain="cache.get(id)"),
    code("10-code-jitter", "RedisProductCache.expiry: Ten Minutes, Give or Take", CAT + "adapter/redis/RedisProductCache.java", 57, 61,
         "And the expiry. [[slnc 300]] Ten minutes, multiplied by a random factor between zero point nine and one point one. "
         "[[slnc 400]] After a restart, thousands of entries are written in the same minute; with jitter they expire over "
         "two minutes instead of the same second, so the database never gets them all back at once.",
         must_contain="JITTER"),
    step("11-step-4", "Step 4: Search Reads Its Own Model", 4,
         "Step four. [[slnc 300]] Ada searches for trail shoes. [[slnc 300]] The search service answers from OpenSearch, a "
         "read model shaped for search: full text, filters by brand and price, facets, and pages with a cursor. [[slnc 400]] "
         "It is filled from catalog and inventory events, never by querying their databases."),
    console("12-real-search", "A Real Search, Captured",
            "THE REQUEST\n  GET /api/v1/search?q=trail&brand=Acme\n"
            "THE ANSWER: 200 OK\n  items        %d on this page\n  first        %s, %s %s\n"
            "  brand facet  Acme %d\n  next page    a cursor (search_after)" % (
                s["items"], s["first"]["name"], s["first"]["price"]["amount"], s["first"]["price"]["currency"],
                s["brandFacet"][0]["count"]),
            "A real search. [[slnc 300]] Twenty items on the first page. [[slnc 300]] The brand facet counts forty three products "
            "by Acme. [[slnc 300]] And instead of a page number, the answer carries a cursor for the next page, which stays fast "
            "however deep you go."),
    step("13-step-5", "Step 5: Inside the Budgets", 5,
         "Step five. [[slnc 300]] Both answers come back well inside their budgets. [[slnc 300]] In the load test on this "
         "laptop, a product page took nine milliseconds and a search ninety five, for ninety nine requests out of a hundred."),
    bullets("14-remember", "Why Reads Are Cheap",
            ["Edge cache: popular pages never reach a service", "Redis cache-aside with jitter and single-flight",
             "Search has its own read model, fed by events", "Budgets are tested: page 9 ms, search 95 ms (p99, locally)"],
            "Why are reads cheap? [[slnc 400]] The edge serves popular pages alone. [[slnc 300]] Redis answers the rest, with "
            "jitter and one load per product. [[slnc 300]] Search has its own read model, fed by events. [[slnc 300]] And the "
            "budgets are checked by load tests."),
    outro("That is browsing and searching. [[slnc 400]] Remember this. [[slnc 300]] Make the common read cheap: cache what "
          "is read often, and give each kind of query a model shaped for it.",
          "request the same product twice and look at the X Cache header of each answer.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Watch X-Cache go from MISS to HIT."]),
]

VIDEO = video("Browse and Search", _cfg)
