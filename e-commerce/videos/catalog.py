"""Every video of the e-commerce course, in upload order (design/VIDEO-PLAN.md section 2).

The upload sheets (videos/<dir>/docs/youtube.md) and the index (videos/README.md) are generated from this list by
common/sheets.py. Descriptions: the first sentence names and defines the topic; no URL schemes, no angle brackets.
"""

COURSE = "The E-commerce Platform: Full System Design Course"
REPO = "github.com/jk-boot-up/system-design (e-commerce)"
AUTHOR = "Jayasekhar Konduru"
COMMON_TAGS = ["system design", "e-commerce", "microservices", "software architecture", AUTHOR, "jk-boot-up"]

PLAYLISTS = {
    "A": "E-commerce System Design: Walkthrough",
    "B": "E-commerce System Design: Services",
    "C": "E-commerce System Design: Operating It",
}

VIDEOS = [
    dict(dir="00-overview", playlist="A", position=1,
         title="E-commerce System Design: Architecture, Request Path and Event Flow",
         description="An overview of an e-commerce platform built as eleven services: how a request travels from the "
                     "edge through the gateway to the services, how checkout runs as a saga, and how events published "
                     "through an outbox keep search, carts, emails and analytics in step. Every part shown is real, "
                     "runnable code.",
         tags=["architecture overview", "saga", "outbox pattern", "kafka", "api gateway"]),
    dict(dir="a1-browse-and-search", playlist="A", position=2,
         title="Browse and Search: Edge Cache, Redis Cache-Aside and an OpenSearch Read Model",
         description="Browsing and search in an e-commerce system: how product pages are answered from an edge cache "
                     "and Redis with jitter and single-flight loading, and how search answers from an OpenSearch read "
                     "model fed by events, inside tested latency budgets.",
         tags=["caching", "redis", "cache aside", "opensearch", "read model", "cqrs"]),
    dict(dir="a2-add-to-cart", playlist="A", position=3,
         title="Add to Cart: Guest Carts, Current Prices and Merge at Sign-in",
         description="The shopping cart in an e-commerce system: guest carts in Redis keyed by a random ID, prices "
                     "always read from the catalogue instead of stored in the cart, a pricing pending mode when the "
                     "catalogue is down, and merging the guest cart into the account at sign-in.",
         tags=["shopping cart", "redis", "guest checkout", "pkce", "keycloak"]),
    dict(dir="a3-checkout", playlist="A", position=4,
         title="Checkout as a Saga: Reserve, Authorise, Commit, Capture, Confirm",
         description="A successful checkout in an e-commerce system, step by step: an idempotency key, a pending "
                     "order, a stock reservation with one conditional update, a card authorisation, commit and capture "
                     "saved as saga steps, and an order confirmed event written through the transactional outbox.",
         tags=["saga pattern", "idempotency", "transactional outbox", "checkout", "distributed transactions"]),
    dict(dir="a4-out-of-stock", playlist="A", position=5,
         title="Out of Stock: How a Conditional Update Prevents Overselling",
         description="What happens when a checkout meets an empty shelf: the stock reservation is one conditional "
                     "update that cannot oversell, payment is never called, and the customer gets a clear 409 naming "
                     "the product.",
         tags=["overselling", "inventory", "race condition", "conditional update", "postgresql"]),
    dict(dir="a5-payment-declined", playlist="A", position=6,
         title="Payment Declined: Saga Compensation in Practice",
         description="Saga compensation explained with a declined card: the reserved stock is released, the order is "
                     "cancelled with a reason, every undo step is saved for recovery, and the customer gets a 402.",
         tags=["saga compensation", "payments", "error handling", "microservices"]),
    dict(dir="a6-payment-timeout", playlist="A", position=7,
         title="Payment Timeout: Handling an Unknown Outcome Safely",
         description="A payment timeout means the outcome is unknown, not failed. This video shows how the checkout "
                     "voids the authorisation, releases the stock, answers 504, and how a reconciler later asks the "
                     "provider what really happened.",
         tags=["timeouts", "payments", "reconciliation", "idempotency", "distributed systems"]),
    dict(dir="a7-cancel-and-refund", playlist="A", position=8,
         title="Cancellation and Refund: A Saga in Reverse",
         description="Cancelling a confirmed order in an e-commerce system: an ownership check that answers 404 for "
                     "other people's orders, a saved cancelling state, refund and stock return retried by a recovery "
                     "job, and an order cancelled event that triggers the email and a stock safety net.",
         tags=["cancellation", "refund", "saga", "recovery job", "security"]),
    dict(dir="a8-event-fan-out", playlist="A", position=9,
         title="Event Fan-out with Kafka: Exactly-once Effects from At-least-once Delivery",
         description="Event fan-out explained: one order confirmed event read by the cart, notification, "
                     "recommendation and analytics services, idempotent consumers that ignore duplicates, the trace "
                     "carried through Kafka, and a dead-letter topic for unreadable events.",
         tags=["kafka", "event driven architecture", "idempotent consumer", "dead letter queue", "outbox"]),
    dict(dir="a9-flash-sale", playlist="A", position=10,
         title="Flash Sale: Admission Control with a Redis Token Bucket",
         description="Surviving a flash sale with admission control: a token bucket per product in Redis, updated by "
                     "one Lua script, admits 200 requests a second and answers the rest with a fast 429, shown with a "
                     "real burst of 3,000 requests.",
         tags=["rate limiting", "token bucket", "redis lua", "flash sale", "load shedding"]),
    dict(dir="a10-dependency-fails", playlist="A", position=11,
         title="When a Dependency Fails: Circuit Breakers, Fallbacks and Catching Up",
         description="Graceful degradation in an e-commerce system: when OpenSearch goes down, a circuit breaker and "
                     "fallback answer searches with a fast 503 while browsing and checkout carry on, and the search "
                     "index catches up from Kafka when it returns.",
         tags=["circuit breaker", "resilience", "graceful degradation", "fallback", "kafka"]),
    dict(dir='b1-api-gateway', playlist="B", position=1,
         title='API Gateway and Edge: TLS, WAF, Token Validation and Distributed Rate Limits',
         description='The API gateway and NGINX edge of an e-commerce platform: TLS, a ModSecurity web application firewall, a five second micro-cache, token validation, rate limits shared in Redis with a safe local fallback, and fast 503s from circuit breakers.',
         tags=['api gateway', 'spring cloud gateway', 'nginx', 'rate limiting', 'waf']),
    dict(dir='b2-catalog', playlist="B", position=2,
         title='Catalog Service: Optimistic Locking with ETag and If-Match, Cache-Aside and an Outbox',
         description="The catalog service of an e-commerce platform: no lost updates with a version column, ETag and If-Match, a Redis cache that never serves an edit's old copy, presigned image uploads, and every change published through the transactional outbox.",
         tags=['optimistic locking', 'etag', 'cache aside', 'postgresql', 'outbox pattern']),
    dict(dir='b3-search', playlist="B", position=3,
         title='Search Service: An OpenSearch Read Model Built from Out-of-order Events',
         description='The search service of an e-commerce platform: a read model in OpenSearch fed only by catalog and stock events, with a version guard per source so late, repeated or reordered events never overwrite newer data.',
         tags=['opensearch', 'read model', 'cqrs', 'event ordering', 'kafka']),
    dict(dir='b4-cart', playlist="B", position=4,
         title='Cart Service: Redis Carts, Live Prices and Exactly-once Emptying',
         description='The cart service of an e-commerce platform: carts as Redis hashes with an expiry set in the same Lua script, prices read live from the catalog, a pricing pending mode when it is down, and a cart emptied exactly once per order.',
         tags=['shopping cart', 'redis', 'lua', 'idempotency', 'circuit breaker']),
    dict(dir='b5-inventory', playlist="B", position=5,
         title='Inventory Service: Reservations That Can Never Oversell',
         description='The inventory service of an e-commerce platform: all-or-nothing reservations with one conditional update per product, locks taken in a fixed order to avoid deadlocks, holds that expire after fifteen minutes, and a test of fifty orders for ten units.',
         tags=['inventory', 'overselling', 'deadlocks', 'postgresql', 'reservations']),
    dict(dir='b6-order', playlist="B", position=6,
         title='Order Service: Idempotency Keys, an Orchestrated Saga and Monthly Partitions',
         description='The order service of an e-commerce platform: one order per idempotency key, a checkout saga that saves every step so a recovery job can finish it, UUIDv7 order IDs and monthly partitions.',
         tags=['saga pattern', 'idempotency', 'orchestration', 'uuidv7', 'partitioning']),
    dict(dir='b7-payment', playlist="B", position=7,
         title='Payment Service: One Payment per Order, Never Charged Twice',
         description='The payment service of an e-commerce platform: the intent is recorded before the provider is called, every call carries the order ID as idempotency key, a reconciler settles unknown outcomes, and a void request always wins.',
         tags=['payments', 'idempotency key', 'reconciliation', 'audit trail', 'distributed systems']),
    dict(dir='b8-notification', playlist="B", position=8,
         title='Notification Service in Go: Kafka, a RabbitMQ Work Queue and a Retry Ladder',
         description='The notification service of an e-commerce platform, written in Go: order events from Kafka become jobs on a RabbitMQ work queue, a sent log and a claim in Redis send each email once in practice, and a retry ladder made of delay queues.',
         tags=['golang', 'rabbitmq', 'retry', 'email', 'idempotent consumer']),
    dict(dir='b9-recommendation', playlist="B", position=9,
         title='Recommendation Service in Python: Counting Each Order Exactly Once with Redis Lua',
         description='The recommendation service of an e-commerce platform, written in Python: products bought together learned from confirmed orders, with one Redis Lua script that marks an event as seen and counts it together.',
         tags=['python', 'redis', 'lua', 'recommendations', 'exactly once']),
    dict(dir='b10-review', playlist="B", position=10,
         title='Review Service on Cassandra: Lightweight Transactions and a Guard Row',
         description='The review service of an e-commerce platform, built on Cassandra: one review per customer per product with a lightweight transaction, counters that never double-count, and retries that finish what a crash left.',
         tags=['cassandra', 'lightweight transactions', 'paxos', 'data modeling', 'nosql']),
    dict(dir='b11-analytics', playlist="B", position=11,
         title='Analytics with ClickHouse: Exact Numbers from At-least-once Events',
         description='Analytics for an e-commerce platform in ClickHouse: order events read by the Kafka engine, a ReplacingMergeTree fact table that collapses duplicates, and refreshable views that keep revenue exact.',
         tags=['clickhouse', 'analytics', 'kafka', 'olap', 'deduplication']),
    dict(dir='c1-observability', playlist="C", position=1,
         title='Observability and SLOs: One Trace Through Kafka and Burn-rate Alerts',
         description='Observability for an e-commerce platform: OpenTelemetry traces carried through the transactional outbox and Kafka, logs linked by trace ID, SLOs measured at the gateway, and multi-window burn-rate alerts generated from one table.',
         tags=['observability', 'opentelemetry', 'slo', 'grafana', 'sre']),
    dict(dir='c2-security', playlist="C", position=2,
         title='Security and the Supply Chain: Trust Boundaries, Service Identity and Signed Images',
         description='Security design for an e-commerce platform: a check at every trust boundary, client-credentials tokens between services, card data kept out with tokenisation, SBOMs, Sigstore keyless signing and a Kyverno policy that only admits signed images.',
         tags=['security', 'supply chain security', 'sigstore', 'kyverno', 'sbom']),
    dict(dir='c3-runbooks', playlist="C", position=3,
         title='Resilience and Runbooks: Outbox Backlog, DLQ Replay, Stuck Sagas and Failover',
         description='Runbooks for an e-commerce platform: how each incident shows itself, how to confirm it, what to do and how to know it is over, for an outbox backlog, dead-letter replay, stuck sagas, broker loss, cache stampede and a flash sale.',
         tags=['runbooks', 'incident response', 'resilience', 'dead letter queue', 'sre']),
]
