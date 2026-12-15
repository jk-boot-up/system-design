"""A4 · Out of stock. Sources: walkthrough scenario `oos`, CheckoutSaga, JdbcStockRepository, a real 409 captured from the stack."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import SAGA, acronyms, bullets, capture_json, checkout_opening, code, console, outro, poster, step, video  # noqa: E402

p = capture_json("oos-409.txt")

_poster, _cfg = poster(
    "Out of Stock",
    "Two shoppers want the last pair of trail shoes. [[slnc 300]] Ada pressed Place order a moment ago, and got it. "
    "[[slnc 300]] Now Bob presses the same button. [[slnc 400]] Let us see why the shop refuses Bob cleanly, and why his "
    "card is never touched.",
    [("OUT OF", "text"), ("STOCK", "accent")], "The reservation fails; nothing is charged",
    ("read stock, then write", "two buyers get the last pair"), ("one conditional update", "exactly one buyer wins"),
    sub="This video shows what happens when a checkout meets an empty shelf.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["SKU TRAIL-RUNNER-42 had one pair.", "Ada bought it a moment ago.", "", "Bob has the same pair in his cart.",
             "He presses Place order.", "Available stock: 0."],
            "Here is the scenario. [[slnc 400]] S K U trail runner forty two had exactly one pair. [[slnc 300]] Ada bought it a "
            "moment ago. [[slnc 400]] Bob still has the same pair in his cart, and he presses Place order. [[slnc 300]] "
            "Available stock is now zero."),
    bullets("03-words", "The Words",
            ["Reservation: stock held for one order", "Conditional update: change a row only if a condition holds",
             "Compensation: undoing an earlier step", "Problem details: a standard error body in JSON"],
            "The words. [[slnc 400]] A reservation holds stock for one order. [[slnc 400]] A conditional update changes a row only "
            "if a condition still holds when it runs. [[slnc 400]] Compensation means undoing an earlier step. [[slnc 400]] And "
            "problem details is a standard shape for error answers."),
    acronyms("04-acronyms", "API", "SKU", "SQL", "JSON", "ID"),
    *checkout_opening(5),
    step("08-step-4", "Step 4: The Reservation Fails", 4,
         "Step four. [[slnc 300]] The order service asks inventory to reserve the pair. [[slnc 300]] The conditional update "
         "finds available zero, which is less than one, so it changes no row. [[slnc 400]] Inventory answers: out of stock."),
    code("09-code-reserve", "The Update That Cannot Oversell",
         "inventory-service/src/main/java/com/jkbootup/ecommerce/inventory/adapter/persistence/JdbcStockRepository.java", 23, 30,
         "This is the update. [[slnc 300]] It only matches where available is at least the quantity. [[slnc 400]] Because the "
         "database checks and writes in one statement, there is no moment between reading the stock and taking it. "
         "[[slnc 300]] Two buyers racing for one pair: one update matches, the other matches nothing.",
         must_contain="available >= :q"),
    step("10-step-5", "Step 5: Cancel, and Never Call Payment", 5,
         "Step five. [[slnc 300]] The order service cancels the order with reason out of stock. [[slnc 400]] The payment "
         "service is never called, so nothing is authorised and there is nothing to undo."),
    code("11-code-saga", "CheckoutSaga: the Reservation Comes Before Payment", SAGA, 94, 104,
         "Here is the saga's first move. [[slnc 300]] On out of stock it cancels and returns at once. [[slnc 300]] If inventory "
         "could not be reached, it still asks inventory to release, in case the reservation happened but the answer was "
         "lost. [[slnc 300]] Payment is only reached after a reservation succeeded.", must_contain="OUT_OF_STOCK"),
    step("12-step-6", "Step 6: 409 Conflict", 6,
         "Step six. [[slnc 300]] Bob gets four oh nine, conflict, naming the S K U. [[slnc 300]] The storefront shows which "
         "item to remove, so he can still buy the rest of his cart."),
    console("13-real", "The Real Answer, Captured From the Running Stack",
            "THE REQUEST\n  POST /api/v1/orders   (Bob, Idempotency-Key: bob-key-1)\n"
            "THE ANSWER: 409 Conflict, in 0.13 s\n"
            "  code     %s\n  detail   %s\n  order    %s\n  status   %s\n  reason   %s\n  traceId  %s" % (
                p["code"], p["detail"], p["order"]["id"], p["order"]["status"], p["order"]["cancelReason"], p["traceId"]),
            "This is the real answer from the running system. [[slnc 400]] Four oh nine, in about a tenth of a second. "
            "[[slnc 300]] The code is out of stock, and the detail names trail runner forty two. [[slnc 400]] The order exists, "
            "and it is cancelled with reason out of stock. [[slnc 300]] And the trace I D lets support find every step of this "
            "request."),
    bullets("14-remember", "Why Nothing Was Charged",
            ["Stock is reserved before money is touched", "One conditional update: no read-then-write race",
             "The order is kept, CANCELLED, with a reason", "The answer names the SKU, with a trace ID"],
            "Why was nothing charged? [[slnc 400]] Stock is reserved before money is touched. [[slnc 300]] The reservation is one "
            "conditional update, so there is no race. [[slnc 300]] The order is kept, cancelled, with its reason. [[slnc 300]] "
            "And the answer names the S K U, with a trace I D."),
    outro("That is a checkout meeting an empty shelf. [[slnc 400]] Remember this. [[slnc 300]] Order the steps so the "
          "cheapest one to undo comes first: hold the stock before you hold the money.",
          "set a product's stock to one, and place two orders for it at the same moment.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Race two orders for the last pair."]),
]

VIDEO = video("Out of Stock", _cfg)
