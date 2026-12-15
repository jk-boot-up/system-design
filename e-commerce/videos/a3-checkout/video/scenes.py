"""A3 · Checkout that succeeds. Sources: walkthrough scenario `checkout`, design/05-sequence-diagrams.md, order-service and
inventory-service code (cut by line range), and a real checkout captured from the local stack (videos/common/captures)."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture_json, code, console, outro, poster, step, video  # noqa: E402

order = capture_json("checkout-201.txt")
oid = order["id"]

_poster, _cfg = poster(
    "Checkout That Succeeds",
    "Ada presses Place order. [[slnc 300]] In about a third of a second, four services and two databases agree that a "
    "pair of trail shoes is hers, and that she paid for it exactly once. [[slnc 400]] Let us follow that click, step by step.",
    [("CHECKOUT", "text"), ("AS A SAGA", "accent")], "Reserve, authorise, commit, capture, confirm",
    ("one big transaction", "locks four services at once"), ("a saga of steps", "each saved, each undoable"),
    sub="This video follows one successful checkout through the e-commerce platform.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["Ada has one pair of Trail Runner 2 in her cart.", "SKU TRAIL-RUNNER-42, 89.90 EUR.", "One pair is left in stock.",
             "", "She presses Place order.", "Her card token is tok_ok: the provider will approve."],
            "Here is the scenario. [[slnc 400]] Ada has one pair of Trail Runner 2 in her cart: S K U trail runner forty two, "
            "eighty nine euro ninety. [[slnc 300]] Exactly one pair is left in stock. [[slnc 400]] She presses Place order, "
            "and the test card token she uses will be approved."),
    bullets("03-words", "The Words",
            ["Saga: steps across services, each with an undo", "Reservation: stock held for one order",
             "Authorise: the bank holds the money", "Capture: the money actually moves",
             "Idempotency key: one key per checkout, so a retry is safe", "Outbox: the event saved with the change"],
            "The words. [[slnc 400]] A saga is a business transaction made of steps across services, and each step has an undo. "
            "[[slnc 400]] A reservation holds stock for one order. [[slnc 400]] To authorise is to ask the bank to hold the money; "
            "to capture is to actually take it. [[slnc 400]] An idempotency key is one key per checkout, so pressing twice is safe. "
            "[[slnc 400]] And the outbox saves the event together with the change."),
    acronyms("04-acronyms", "API", "JWT", "SKU", "SQL", "ID"),
    step("05-step-1", "Step 1: Ada Presses Place Order", 1,
         "Step one. [[slnc 300]] Ada presses Place order. [[slnc 300]] The storefront adds the idempotency key it created when "
         "the checkout page opened, and her access token from its own session store. [[slnc 400]] The browser never sees the "
         "token, so a script injected into the page has nothing to steal."),
    step("06-step-2", "Step 2: The Gateway Checks", 2,
         "Step two, the gateway. [[slnc 300]] It checks the token's signature, issuer and audience. [[slnc 300]] It applies "
         "Ada's own checkout limit: three orders, then one every five seconds. [[slnc 300]] Then it routes the call to the "
         "order service."),
    step("07-step-3", "Step 3: A PENDING Order and a Snapshot", 3,
         "Step three. [[slnc 300]] The order service stores the idempotency key and a pending order, in one transaction. "
         "[[slnc 400]] Then it asks the cart service for a snapshot of the cart, with current prices. [[slnc 300]] It never "
         "trusts a price sent by the browser."),
    step("08-step-4", "Step 4: Reserve the Stock", 4,
         "Step four, the reservation. [[slnc 300]] The inventory service reserves the stock with one conditional update per "
         "line. [[slnc 400]] If two buyers race for the last pair, only one update can match, so the shop can never sell the "
         "same pair twice."),
    code("09-code-reserve", "JdbcStockRepository.tryReserve: one conditional update",
         "inventory-service/src/main/java/com/jkbootup/ecommerce/inventory/adapter/persistence/JdbcStockRepository.java", 23, 30,
         "Here is the real code. [[slnc 300]] One update takes the quantity from available and adds it to reserved, but only "
         "where available is at least the quantity. [[slnc 400]] The database checks and changes the row in one step. "
         "[[slnc 300]] If no row matched, the answer is false: out of stock.", must_contain="available >= :q"),
    step("10-step-5", "Step 5: Authorise the Card Token", 5,
         "Step five. [[slnc 300]] The payment service asks the provider to authorise the card token. [[slnc 300]] The platform "
         "never sees a card number: the browser handed it straight to the provider, and got back a token."),
    step("11-step-6", "Step 6: Commit and Capture", 6,
         "Step six. [[slnc 300]] The order service commits the reservation, then captures the payment. [[slnc 400]] Each step "
         "is saved before the next one starts. [[slnc 300]] So if the service crashes in the middle, a recovery job picks the "
         "order up exactly where it stopped."),
    code("12-code-steps", "SagaStep: where a checkout can stop and resume",
         "order-service/src/main/java/com/jkbootup/ecommerce/order/domain/SagaStep.java", 4, 6,
         "These are the saga's saved steps. [[slnc 300]] Started, stock reserved, payment authorised, stock committed, payment "
         "captured, completed. [[slnc 400]] The last three are for the way back: compensating, compensated, refunding.",
         must_contain="STOCK_RESERVED"),
    step("13-step-7", "Step 7: CONFIRMED, and an Event in the Outbox", 7,
         "Step seven. [[slnc 300]] The order becomes confirmed. [[slnc 300]] In the same transaction, an order confirmed event "
         "is written to the outbox table. [[slnc 400]] A relay sends it to Kafka afterwards, so the event exists if, and only "
         "if, the order really was confirmed."),
    step("14-step-8", "Step 8: 201 Created", 8,
         "Step eight. [[slnc 300]] Ada gets two oh one, created. [[slnc 300]] If she double clicks, or her browser retries, the "
         "same key returns this same order, and nothing is called again."),
    console("15-real", "The Real Exchange, Captured From the Running Stack",
            "THE REQUEST\n"
            "  POST /api/v1/orders\n"
            "  Idempotency-Key: ada-key-1\n"
            '  {"paymentToken": "tok_ok"}\n'
            "THE ANSWER: 201 Created, in 0.36 s\n"
            "  id      %s\n"
            "  status  %s\n"
            "  line    %s x %d  %s %s\n"
            "THE SAME REQUEST AGAIN, same key\n"
            "  200 OK in 0.09 s\n"
            "  id      %s  <- SAME ORDER" % (
                oid, order["status"], order["lines"][0]["sku"], order["lines"][0]["quantity"],
                order["total"]["amount"], order["total"]["currency"], oid),
            "This is a real exchange, captured from the running system. [[slnc 400]] The request carries the idempotency key "
            "ada key one, and the test card token. [[slnc 400]] The answer, two oh one, created, in about a third of a second: "
            "status confirmed, one pair, eighty nine euro ninety. [[slnc 500]] The same request again, with the same key, "
            "answers in under a tenth of a second, with the same order I D. [[slnc 300]] Nothing was reserved or charged twice."),
    bullets("16-remember", "What Makes It Safe",
            ["Prices come from the cart snapshot, never from the browser", "Stock: one conditional update per line",
             "Every saga step is saved before the next", "The event is written with the change (outbox)",
             "The idempotency key turns a retry into a read"],
            "What makes this checkout safe? [[slnc 400]] Prices come from the server, never from the browser. [[slnc 300]] Stock "
            "is taken with one conditional update. [[slnc 300]] Every saga step is saved before the next. [[slnc 300]] The event "
            "is written together with the change. [[slnc 300]] And the idempotency key turns a retry into a simple read."),
    outro("That is a checkout that succeeds. [[slnc 400]] Remember this. [[slnc 300]] A checkout is not one big transaction "
          "across services; it is a saga of small saved steps, each with an undo, guarded by one idempotency key.",
          "press Place order twice with the same key, and check that only one order and one payment exist.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Place the same order twice with one key."]),
]

VIDEO = video("Checkout That Succeeds", _cfg)
