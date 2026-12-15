"""B1 · API gateway and edge. Source: services/api-gateway/design/README.md, the gateway code and the edge WAF rules."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture_json, code, console, mapfig, outro, poster, video  # noqa: E402

GW = "api-gateway/"
J = GW + "src/main/java/com/jkbootup/ecommerce/gateway/"

_poster, _cfg = poster(
    "The API Gateway and the Edge",
    "Every request to the shop passes two doors. [[slnc 300]] An N G I N X edge, and a Spring Cloud gateway behind it. "
    "[[slnc 400]] Neither holds any business data. [[slnc 300]] Their job is to keep everything behind them safe, fast and "
    "fair.",
    [("THE API", "text"), ("GATEWAY", "accent")], "TLS, firewall, routing, tokens, rate limits",
    ("every service guards itself", "eleven copies of the same rules"), ("one front door", "rules in one place, checked again inside"),
    sub="This video looks inside the shop's front door: the edge and the A P I gateway.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Edge: TLS and HTTP/2, firewall, 5 s micro-cache", "Gateway: route each path to one service",
             "Validate tokens: signature, expiry, issuer, audience", "Rate-limit per user, per address, per hot SKU",
             "Answer 503 fast when a service is down", "", "Never: hold business data, retry non-idempotent calls"],
            "What does it do? [[slnc 400]] The edge ends T L S, runs a web application firewall, and micro-caches anonymous "
            "reads for five seconds. [[slnc 400]] The gateway routes each public path to one service, validates tokens, and "
            "rate-limits per user, per address and per popular product. [[slnc 400]] When a service is down, it answers five oh "
            "three at once. [[slnc 400]] It never holds business data, and never retries a request that is not safe to repeat."),
    acronyms("03-acronyms", "TLS", "WAF", "JWT", "HTTP", "SKU", "OWASP"),
    mapfig("04-map", "Where It Sits", "place",
           "Here it is on the map. [[slnc 300]] The customer reaches the edge over H T T P S. [[slnc 300]] The edge passes A P I "
           "calls to the gateway, which routes them to the catalog, the order service and the rest. [[slnc 300]] Its token "
           "buckets live in Redis, shared by every gateway pod."),
    bullets("05-guarantees", "What It Guarantees",
            ["Limits hold across replicas: one Lua script in Redis", "Redis down: a local bucket at 25 %, not a free-for-all",
             "A slow service cannot exhaust it: 2 s limit, 12 s for checkout", "/internal/** is never public",
             "A popular page reaches services once per 5 s", "Every request carries an X-Request-Id"],
            "What does it guarantee? [[slnc 400]] Limits hold across replicas, because one Lua script in Redis decides. "
            "[[slnc 300]] If Redis is down, each pod decides alone with a quarter of the limit: not an outage, and not a free "
            "for all. [[slnc 400]] A slow service cannot exhaust the gateway: each route has a time limit, two seconds, or "
            "twelve for checkout, and a circuit breaker. [[slnc 400]] Internal A P Is are never public. [[slnc 300]] And every "
            "request carries a request I D that every hop logs."),
    code("06-code-degraded", "RedisTokenBuckets.take: Redis First, Then Local", J + "adapter/admission/RedisTokenBuckets.java", 60, 75,
         "Here is the degraded mode. [[slnc 300]] The gateway runs the bucket script in Redis, with a fifty millisecond "
         "timeout. [[slnc 300]] On any error, it counts the event, and decides with a local bucket scaled to a quarter of the "
         "policy. [[slnc 400]] With four gateway pods, the shop then admits about what it would with Redis, never four times "
         "as much.", must_contain="onErrorResume"),
    code("07-code-waf", "The Firewall: One Narrow Exception", GW + "edge/waf/before-crs.conf", 21, 26,
         "The edge runs the O W A S P core rule set on ModSecurity. [[slnc 300]] It blocks injection, cross site scripting and "
         "known scanners. [[slnc 400]] One real lesson from the load tests: a shopper searching for the brand Northwind got "
         "four oh three, because Northwind is also the name of a sample database. [[slnc 300]] Rule one thousand and three "
         "switches off exactly that one rule, for exactly two arguments, on exactly the search paths. [[slnc 300]] Every "
         "other rule still checks them.", must_contain="id:1003"),
    bullets("08-failure", "When Things Fail",
            ["Redis down: local buckets at 25 %, health stays UP", "A service down: 503 within its time limit, then at once",
             "Keycloak down: tokens still validate with cached keys", "A gateway pod lost: NGINX retries the next pod",
             "A service replaced: DNS cached 10 s, idle connections dropped at 30 s"],
            "And when things fail. [[slnc 400]] Redis down: local buckets, and the gateway stays healthy. [[slnc 300]] A service "
            "down: its route answers five oh three, the others carry on. [[slnc 300]] Keycloak down: tokens keep validating "
            "with the keys already cached. [[slnc 400]] And when a service is replaced and gets a new address, the gateway "
            "follows within seconds. [[slnc 300]] That last one was found by running the stack, where Docker's resolver would "
            "otherwise have pointed at the old address for ten minutes."),
    bullets("09-decisions", "The Decisions Behind It",
            ["Two layers: NGINX for TLS, firewall and cache; Spring Cloud Gateway for routes and tokens",
             "Each service validates the token again: defence in depth", "No aggregation: one path, one service",
             "Rate limits in Redis, with a local fallback"],
            "The decisions behind it. [[slnc 400]] Two layers: N G I N X does what it does best, T L S, the firewall and caching; "
            "the gateway does routing and tokens. [[slnc 400]] Every service checks the token again, so a mistake in the gateway "
            "is not a hole. [[slnc 300]] No aggregation: each path goes to exactly one service. [[slnc 300]] And limits are "
            "shared in Redis, with a safe local fallback."),
    outro("That is the front door. [[slnc 400]] Remember this. [[slnc 300]] A gateway protects the services behind it, but "
          "it is never the only check: every service still validates what it receives.",
          "stop Redis and send a burst of requests: count how many the gateway still admits.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Stop Redis; watch the local buckets."]),
]

VIDEO = video("API Gateway and Edge", _cfg)
