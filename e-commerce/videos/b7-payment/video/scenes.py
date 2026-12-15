"""B7 · payment-service. Source: services/payment-service/design/README.md and its code."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import SAGA, acronyms, bullets, capture_json, code, console, mapfig, outro, poster, video  # noqa: E402

P = "payment-service/src/main/java/com/jkbootup/ecommerce/payment/"

_poster, _cfg = poster(
    "The Payment Service",
    "Money is the one thing a shop must never get wrong. [[slnc 300]] Not once, not twice, never for a cancelled order. "
    "[[slnc 400]] The payment service stands between the shop and the payment provider, and it trusts neither the network "
    "nor its own process to stay up.",
    [("PAYMENT", "text"), ("SERVICE", "accent")], "One payment per order, never charged twice",
    ("call, then record", "a crash loses the charge"), ("record intent, then call", "every charge is accounted for"),
    sub="This video looks inside the payment service.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Authorises, captures, voids and refunds via the provider", "Exactly one payment per order",
             "Settles unknown outcomes; voids late successes", "Keeps an append-only audit trail", "",
             "Never: see card numbers, decide checkout, talk to customers"],
            "What does it do? [[slnc 400]] It authorises, captures, voids and refunds through the provider. [[slnc 300]] It "
            "keeps exactly one payment per order. [[slnc 300]] It settles unknown outcomes, voids late successes, and keeps an "
            "append only audit trail. [[slnc 400]] It never sees a card number: the browser hands the card to the provider "
            "and gets a token."),
    acronyms("03-acronyms", "API", "ID", "SLA"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Only the order service calls it. [[slnc 300]] It calls the provider, always with the order "
           "I D as the key. [[slnc 300]] And it keeps payments and every attempt in its own PostgreSQL database."),
    bullets("05-guarantees", "What It Guarantees",
            ["One payment per order: order_id UNIQUE", "No double charge: the order ID is the provider's idempotency key",
             "No charge for a cancelled order: a void request always wins", "Nothing settled in the dark: AUTHORIZING committed first",
             "Full audit: payment_attempts rows are never updated"],
            "What does it guarantee? [[slnc 400]] One payment per order. [[slnc 300]] No double charge, because every provider "
            "call carries the order I D as its key. [[slnc 300]] No charge for a cancelled order: a void request is stored even "
            "before authorisation, and it always wins. [[slnc 300]] Nothing settled in the dark. [[slnc 300]] And a full audit "
            "trail that is never rewritten."),
    code("06-code-intent", "PaymentService.authorize: Intent First, Then the Call", P + "application/PaymentService.java", 41, 52,
         "Here is the order of operations. [[slnc 300]] First, in its own transaction, the payment row is created in state "
         "authorising, or the existing one is returned. [[slnc 300]] Only after that commits does the service call the "
         "provider. [[slnc 400]] If the process dies during the call, the row is still there, unsettled, and the reconciler "
         "will ask the provider about it.", must_contain="Payment.authorizing"),
    code("07-code-reconcile", "PaymentService.reconcile", P + "application/PaymentService.java", 139, 155,
         "And the reconciler's core. [[slnc 300]] Ask the provider by the order's key. [[slnc 300]] If it approved, record it, "
         "and void at once when a void was requested. [[slnc 300]] If it is still unsure, try again next pass. [[slnc 300]] If "
         "it never heard of the payment, settle it as declined.", must_contain="provider.lookup"),
    bullets("08-proof", "Proved With a Real Race",
            ["Order cancelled while the provider is still deciding", "The provider then approves: a late success",
             "The void request wins: the authorisation is voided", "The customer is never charged"],
            "This was proved with a real race. [[slnc 300]] The order is cancelled while the provider is still deciding. "
            "[[slnc 300]] Then the provider approves. [[slnc 300]] The stored void request wins, the authorisation is voided, "
            "and the customer is never charged."),
    bullets("09-failure", "When Things Fail",
            ["Provider timeout: outcome unknown, reconciled every 20 s", "Process crash mid-call: the AUTHORIZING row remains",
             "Provider down: order-service gets a fast failure", "Kafka down: outbox rows wait"],
            "When things fail. [[slnc 400]] A provider timeout leaves the outcome unknown, and the reconciler settles it every "
            "twenty seconds. [[slnc 300]] A crash mid call leaves a row to settle. [[slnc 300]] A provider outage fails fast. "
            "[[slnc 300]] And events wait in the outbox."),
    outro("That is the payment service. [[slnc 400]] Remember this. [[slnc 300]] Write down what you are about to do before "
          "you call anyone else, and give every external call a key that makes repeating it safe.",
          "cancel an order while its payment is still authorising, and read its audit trail.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Cancel mid-payment; read the audit."]),
]

VIDEO = video("Payment Service", _cfg)
