# 0. Ticket booking: holds, payment, confirmation

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), [07 state](../07-state-diagrams.md), `application.yml`, `service/BookingService.java`.
Acronyms spelled out: API, ID (I D), SQL, HTTP.

## Scene 1: Opening (20 s)
**On screen:** title; a seat map with a few seats highlighted.
**Narration:** This video is presented by Jayasekhar Konduru. Fifty thousand people want the same twenty thousand seats, at the same minute. Each seat can be sold once. This system is built around that one rule. Let us see how.

## Scene 2: The buyer's path (100 s)
**On screen:** THE REQUESTS: `GET /api/v1/events/{id}/seats` → seat map. `POST /api/v1/events/{id}/holds {"seats":["C-3","C-4"]}` → `201 {id, seats, totalCents, expiresAt, secondsLeft}`. `POST /api/v1/holds/{id}/confirm {"paymentToken":"pay_abc"}` → `201` booking. States of a seat: AVAILABLE → HELD → SOLD.
**Narration:** The buyer's path has three steps. Look at the seat map. Hold seats. Pay. [pause] A hold takes up to six seats, for two minutes by default. The answer says when it ends. During that time, nobody else can take those seats. Then the buyer confirms with a payment token. The seats become sold, and a booking is written. [pause] If the buyer does nothing, the hold simply runs out, and the seats are available again.

## Scene 3: Three tables (80 s)
**On screen:** `seats` (one row per seat: AVAILABLE, HELD, SOLD); `holds` (ACTIVE, PAYING, CONFIRMED, EXPIRED, RELEASED); `bookings` (one per hold). Nodes booking-1 :20181, booking-2 :20182. PostgreSQL = truth; Redis = waiting room only.
**Narration:** The data is three tables. A row for each seat. A row for each hold. A row for each booking. PostgreSQL is the truth. Redis is used for only one thing, the waiting room, which comes in the last video. The two nodes keep no state. Any node can take any request.

## Scene 4: The one rule (100 s)
**On screen:** INPUT: two buyers click seat C-3 at the same instant. Steps: both ask the database to lock row C-3 → one gets the lock, sees AVAILABLE, marks it HELD; the other waits, then sees HELD → `409 SEATS_UNAVAILABLE` listing `["C-3"]`. RESULT: one winner.
**Narration:** Here is the input. Two buyers click the same seat at the same instant. [pause] Both ask the database to lock that seat's row. The database lets one go first. It sees the seat is available, and marks it held. The other buyer waits a moment, then sees the seat held. [pause] Here is the result. One hold. The other buyer gets four zero nine, with the list of seats that are taken. No code outside the database decides who wins.

## Scene 5: Payment and time (80 s)
**On screen:** confirm: mark hold PAYING, protect seats at least 30 s → charge (outside any transaction) → sell seats and write the booking in one transaction. Declined → hold returns to ACTIVE. Too late → `410 HOLD_EXPIRED` and refund.
**Narration:** Payment is slow, and can fail. So it is not done inside a database transaction. The system first protects the seats for at least thirty seconds. Then it charges. Then it sells the seats, in a short transaction. If the card is declined, the buyer keeps the hold and can try another card. If time ran out anyway, the payment is refunded.

## Scene 6: The rush (60 s)
**On screen:** 300 buyers, 100 seats, a waiting room admitting 50 a second: no seat sold twice.
**Narration:** When a famous event goes on sale, buyers arrive all at once. A waiting room in Redis lets them in at a steady rate. The test sends three hundred buyers for one hundred seats. Not one seat is sold twice.

## Scene 7: What is simulated (40 s)
**On screen:** payments: tokens starting `pay_` approved; `pay_declined` declined. Open: real provider, reconciliation, load test.
**Narration:** Payments are simulated. A token that starts with pay underscore is approved. A real provider is not connected. A crash between a charge and a sale is not fully closed, and a reconciliation job is on the open list. And the speed is not measured.

## Scene 8: Closing (15 s)
**Narration:** One row for each seat, and the database decides. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
