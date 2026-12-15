"""B9 · recommendation-service (Python). Source: services/recommendation-service/design/README.md and its code."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, code, mapfig, outro, poster, video  # noqa: E402

_poster, _cfg = poster(
    "The Recommendation Service",
    "Customers who bought this also bought. [[slnc 300]] A small Python service learns it from confirmed orders, and answers "
    "in one Redis read. [[slnc 400]] The interesting part is counting each order exactly once, even when Kafka delivers it "
    "twice.",
    [("RECOMMENDATION", "text"), ("SERVICE", "accent")], "Co-purchase counts, counted exactly once",
    ("mark seen, then count", "a crash between them loses or doubles"), ("one Lua script", "both or neither"),
    sub="This video looks inside the recommendation service, written in Python.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Learns which products are bought together", "Answers the top N partners in one Redis read",
             "Counts each order once, however often delivered", "", "Never: personalise, filter stock, store orders"],
            "What does it do? [[slnc 400]] It learns which products are bought together, from confirmed orders. [[slnc 300]] "
            "It answers the top partners of a product in one Redis read. [[slnc 300]] And it counts each order once. "
            "[[slnc 400]] It does not personalise, and it does not filter out of stock products: the shop front hides those."),
    acronyms("03-acronyms", "SKU", "ID", "TTL"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Order confirmed events arrive from Kafka. [[slnc 300]] One Lua script updates Redis. "
           "[[slnc 300]] And product pages ask, through the gateway, for the products bought together."),
    code("05-code-script", "One Script: Seen and Counted, Together", "recommendation-service/src/recommendation/adapters/redis_store.py", 15, 25,
         "Here is the whole trick. [[slnc 300]] The script first sets a seen key for the event, only if it does not exist, "
         "for fourteen days. [[slnc 300]] If it already existed, the order was counted: return. [[slnc 400]] Otherwise, every "
         "pair of products in the order gets one more count, and each list is trimmed to its two hundred strongest "
         "partners. [[slnc 300]] Redis runs a script as one step, so a crash can neither count twice nor mark seen without "
         "counting.", must_contain="ZINCRBY"),
    bullets("06-guarantees", "What It Guarantees",
            ["Each order counts exactly once: SET NX inside the script", "No order skipped: offset committed after the script",
             "Bounded memory: 200 partners per product, 50 products per order", "Fast reads: ZRANGE ... REV, cacheable 5 min",
             "Optional: Redis down is a 503 in milliseconds"],
            "What it guarantees. [[slnc 400]] Each order counts exactly once. [[slnc 300]] No order is skipped, because the Kafka "
            "offset is committed after the script returns. [[slnc 300]] Memory is bounded. [[slnc 300]] Reads are one sorted "
            "set range. [[slnc 300]] And the whole service is optional: if Redis is down, it answers five oh three at once, "
            "and the product page simply leaves the section out."),
    bullets("07-tradeoff", "A Trade-off, Written Down",
            ["The script touches one key per product in the order", "Fine on one Redis primary with a replica",
             "Redis Cluster: one hash tag puts it all on one shard", "~600 MB for 100,000 products: acceptable"],
            "A trade off, written down in the design. [[slnc 300]] The script touches one key per product in the order. "
            "[[slnc 300]] On one Redis primary that is fine. [[slnc 300]] In a Redis cluster, all keys would need one hash tag, "
            "putting the data on one shard: at about six hundred megabytes for a hundred thousand products, that is "
            "acceptable."),
    outro("That is the recommendation service. [[slnc 400]] Remember this. [[slnc 300]] When marking an event as seen and "
          "acting on it must happen together, do both in one atomic step.",
          "deliver the same order event twenty times at once, and check the counts went up by one.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "20 duplicates; counts move once."]),
]

VIDEO = video("Recommendation Service", _cfg)
