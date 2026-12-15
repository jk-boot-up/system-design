"""B2 · catalog-service. Source: services/catalog-service/design/README.md and its code."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture_json, code, console, mapfig, outro, poster, video  # noqa: E402

C = "catalog-service/src/main/java/com/jkbootup/ecommerce/catalog/"

_poster, _cfg = poster(
    "The Catalog Service",
    "Products, categories, prices and pictures. [[slnc 300]] The catalog is the most read service in the shop, and staff "
    "edit it all day. [[slnc 400]] It has to be fast for millions of reads, and safe when two people edit the same "
    "product at once.",
    [("CATALOG", "text"), ("SERVICE", "accent")], "Conditional edits, cache-aside, an outbox",
    ("last write wins", "one editor's change silently lost"), ("version + If-Match", "the second editor is told"),
    sub="This video looks inside the catalog service.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Owns products, categories, prices, attributes, images", "Lets staff edit without overwriting each other",
             "Signs short-lived upload URLs for images", "Publishes every change as ProductChanged",
             "Answers price lookups for carts", "", "Never: search, hold stock, call another service"],
            "What does it do? [[slnc 400]] It owns products, categories, prices, attributes and image references. [[slnc 300]] "
            "It lets staff edit without overwriting each other. [[slnc 300]] It signs short-lived upload links, so image bytes "
            "go straight to object storage. [[slnc 300]] It publishes every change as an event, and answers price lookups for "
            "carts. [[slnc 400]] It never searches, never holds stock, and never calls another service."),
    acronyms("03-acronyms", "API", "SQL", "JDBC", "ORM", "URL", "ETag", "ADR"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Calls arrive through the gateway, and the cart service asks it for prices. [[slnc 300]] "
           "It reads through Redis, keeps products and its outbox in PostgreSQL, and publishes catalog events to Kafka."),
    bullets("05-guarantees", "What It Guarantees",
            ["No lost updates: version, ETag, If-Match", "A change and its event are never separated",
             "Consumers can order events by catalogVersion", "Redis is optional: errors read as a miss",
             "Only real uploads are attached (at most 5 MB)", "Shoppers see only ACTIVE products"],
            "What does it guarantee? [[slnc 400]] No lost updates. [[slnc 300]] A change and its event are never separated. "
            "[[slnc 300]] Every event carries a catalog version, so consumers can put them in order. [[slnc 300]] Redis is "
            "optional. [[slnc 300]] Only uploads that really exist are attached. [[slnc 300]] And shoppers only ever see "
            "active products."),
    code("06-code-version", "JdbcProductRepository.update: Only If Nobody Else Did", C + "adapter/persistence/JdbcProductRepository.java", 71, 80,
         "Here is how a lost update is prevented. [[slnc 300]] Every product has a version. [[slnc 300]] A read returns it as "
         "an E tag; an edit must send it back in an If Match header. [[slnc 400]] The update matches only where the version "
         "is still the one the editor saw. [[slnc 300]] If another edit committed first, zero rows change, and the second "
         "editor gets four one two, precondition failed, and must reload. [[slnc 300]] Without If Match at all, the answer is "
         "four two eight.", must_contain="version = :expected"),
    code("07-code-cache", "CatalogService.product: Cache-Aside Without Stale Writes", C + "application/CatalogService.java", 73, 85,
         "Reads go through Redis. [[slnc 300]] On a miss, one request per product loads from PostgreSQL. [[slnc 300]] The "
         "eviction counter closes a subtle gap: if an edit committed while this read was in flight, the old copy it read is "
         "not written back to the cache. [[slnc 300]] Entries expire after ten minutes, plus or minus ten percent.",
         must_contain="evictions.get()"),
    bullets("08-failure", "When Things Fail",
            ["Redis down: reads go to PostgreSQL", "Kafka down: writes succeed; the outbox waits",
             "Object storage down: uploads fail; products unaffected", "Two editors at once: one 200, one 412",
             "Crash after publish, before marking: re-sent; consumers ignore it"],
            "When things fail. [[slnc 400]] Redis down: reads go to PostgreSQL. [[slnc 300]] Kafka down: edits still succeed, "
            "and the outbox waits, so search is behind, but never wrong. [[slnc 300]] Object storage down: uploads fail, "
            "nothing else does. [[slnc 300]] And a crash right after publishing just sends the batch again; consumers ignore "
            "duplicates by event I D, and older versions by catalog version."),
    bullets("09-decisions", "The Decisions Behind It",
            ["PostgreSQL with JSONB attributes (ADR 0008)", "Plain JDBC, no ORM (ADR 0010)",
             "Optimistic concurrency with ETag / If-Match", "Images by presigned URL, straight to S3 storage",
             "Transactional outbox for events (ADR 0005)"],
            "The decisions behind it. [[slnc 400]] PostgreSQL, with flexible attributes in a JSON column. [[slnc 300]] Plain "
            "J D B C instead of an O R M, so every query is visible. [[slnc 300]] Optimistic concurrency, because edits "
            "rarely collide. [[slnc 300]] Images uploaded straight to storage by signed U R L. [[slnc 300]] And the outbox for "
            "every event."),
    outro("That is the catalog. [[slnc 400]] Remember this. [[slnc 300]] When edits rarely collide, a version number and "
          "one conditional update are all it takes to never lose one.",
          "edit one product from two browser tabs, and see which tab is told to reload.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Edit one product in two tabs."]),
]

VIDEO = video("Catalog Service", _cfg)
