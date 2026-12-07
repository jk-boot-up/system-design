# 10 Event and message catalogue
No broker. State changes the platform would publish (open item): 
| Event | When | Consumers |
|---|---|---|
| `SeatsHeld {event, hold, seats, expiresAt}` | hold committed | analytics, seat-map push |
| `HoldExpired {hold}` | sweeper or lazy expiry | seat-map push |
| `BookingConfirmed {booking, event, seats, amount}` | confirm commits | notification (project 05: ticket email), accounting |
| `PaymentRefunded {hold}` | hold lost after charge | accounting |
Today the seat map is read by polling `GET /events/{id}/seats`. Provider calls carry the idempotency key `holdId:token`; waiting-room state lives in Redis (`INCR` ticket counter, `admitted` counter, pass keys).
