# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Written first, checked against the code, rendered later.

| # | Script |
|---:|---|
| 0 | [Ticket booking: holds, payment, confirmation](00-overview.md) |
| 1 | [The seat row is the lock](01-seat-row-lock.md) |
| 2 | [Holds and lazy expiry](02-holds-and-expiry.md) |
| 3 | [Payment outside the transaction, refunds on a lost race](03-payment.md) |
| 4 | [Avoiding deadlocks with ordered locks](04-lock-order.md) |
| 5 | [The waiting room and the on-sale rush](05-waiting-room.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `booking-service` (`store/BookingStore`, `service/BookingService`, `service/WaitingRoom`, `core/SeatLabels`, `core/SimulatedPayments`, `application.yml`, the migration), the ADRs, [09 API](../09-api-catalogue.md) and the tests in `BookingIT`.
Said plainly: payments are simulated (tokens starting `pay_`); a crash between charge and sale is not closed (a reconciliation job is open); throughput is not measured, the capacity numbers are arithmetic;
measured: 50 racers on one seat gave one winner, 60 buyers on overlapping triples finished without deadlock or oversell, 300 buyers for 100 seats never sold a seat twice, 20 buyers across two nodes in the smoke test.
