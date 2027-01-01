# Specification

## 1. The problem

Guests search for a room in a city, choose dates, and book. Hotels want full houses. The difficult part is small and sharp: the last room of a wanted
night, asked for by many people at once, while each of them needs minutes to pay, the payment provider sometimes gives no answer, and some of the guests who
book will never arrive.

The hotels, towns and prices in this project are invented.

## 2. Words used here

| Word | Meaning |
|---|---|
| Night | A calendar date of the hotel. The night of 14 May ends on the morning of 15 May |
| Stay | The nights from check-in up to, but not including, check-out |
| Room type | Rooms that are sold as equal, for example "Double" with 40 rooms |
| Hold | Rooms taken for a guest who has not paid yet; it ends by itself |
| Sell limit | How many rooms of a type may be taken for one night: the rooms, plus the overbooking |
| Walk | To send a guest with a valid reservation to another hotel, because every room is occupied |
| No-show | A guest who never arrives and never cancels |
| Business date | The date at the front desk. It changes at six in the morning, not at midnight |
| Rate plan | A price together with a promise: `FLEX` can be cancelled, `SAVER` is 12 % cheaper and cannot |

## 3. What the system does

**Guests**

1. Search a city for a stay, a number of guests and rooms; cheapest first, with the price of both plans.
2. Hold 1 to 5 rooms of one type for 1 to 30 nights. The hold lasts ten minutes. A guest has at most three open holds.
3. Pay. A declined card leaves the hold in place for another try.
4. See and cancel their own reservations. `FLEX` is refunded in full until check-in time two days before; later the first night is kept.

**Hotels**

5. Add hotels and room types; nights are on sale 180 days ahead and more are opened automatically.
6. Change the number of rooms, the overbooking percentage or the price for a range of nights.
7. Check guests in, with a room number, and out. An early departure puts the remaining nights back on sale.
8. Preview the distribution of rooms, and ask what overbooking percentage would be cheapest.

**The system by itself**

9. Ends overdue holds, settles payments without an answer, pays refunds, marks no-shows when the hotel's own day is over, and sends events.

## 4. Rules that must always hold

| Rule | Where it is enforced | Where it is tested |
|---|---|---|
| For each night, held + sold ≤ sell limit | Conditional update; `CHECK never_above_the_limit` | A hundred guests and three rooms; overlapping stays of every length |
| All nights of a stay, or none | One transaction | One full night refuses the whole stay |
| The counters equal what the reservations add up to | Same transaction; the `consistency` audit | After every integration test |
| One request with one key makes one reservation | Primary key `(guest, key)` | The same key twenty times at once |
| One reservation is charged at most once per attempt | Payment key, and the status `PAYING` | Paying twice; a process that dies after the charge |
| Rooms are never released while the money may have moved | `PAYING` has no way to `EXPIRED` | A lost answer; a provider that is down |
| Two guests never share a room | Exclusion constraint `one_guest_per_room` | Two desks; the direct attempt in SQL |

## 5. How good it has to be

| Quality | Goal | Why this number |
|---|---|---|
| Hold | 99 % under 300 ms | The guest is waiting and other guests are, too |
| Search | 99 % under 200 ms | People change dates again and again |
| Availability of booking | 99.95 % a month, 22 minutes of failure | A lost booking goes to a competitor |
| Age of a search result | 30 s at worst | Long enough to help, short enough not to annoy |
| Lost confirmed reservations | None | It is a contract, and it has been paid |
| Undecided payments | Settled within 1 minute after the provider is back | The rooms are blocked for as long as it takes |

Consistency is chosen over availability for booking: with no primary database, no rooms are sold. Search is the other way round: an old answer is better than none.

## 6. Architecture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>

## 7. The life of a reservation

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--the-life-of-a-reservation.dark.svg">
  <img alt="The life of a reservation diagram" src="diagrams/spec--the-life-of-a-reservation.light.svg">
</picture>

## 8. Not part of it

Room types mixed in one reservation; changing the dates of a reservation (cancel and book again); children's prices, taxes and vouchers; reviews; photos;
search on a map; other sales channels; a user interface. The [interview guide](16-interview-guide.md) explains how some of these would be added.

## 9. Where to go on

- The big picture: [high-level design](01-high-level-design.md). The tables: [database design](04-database-design.md).
- Why it is built like this: [decision records](adr/README.md).
- Watch it work: [the animation](walkthrough/index.html).
