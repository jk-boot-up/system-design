# 0006 — One service and one database, with clear modules inside

## Context

Inventory, reservations, prices, search and front desk could each be a service. The heart of the system is one rule: the counters of the nights
and the reservations must always agree. The numbers are small: 700,000 bookings a day are 8 a second.

## Options

| Option | What it costs |
|---|---|
| A service each for inventory, reservation and payment, each with its own database | The rule spans two databases: a saga, compensations, and minutes in which the two disagree |
| The same services on one shared database | All the network calls and none of the independence |
| One service with modules | One release for all; the team has to keep the borders by itself |

## Decision

One service, `reservation-service`, and one PostgreSQL. The hold, the counters, the idempotency key and the event are written in one transaction,
so there is nothing to compensate. The borders inside are packages: `core` knows no framework, `inventory` alone changes counters when rooms are taken,
`search` can read availability but not sell.

The payment provider is a process of its own, because in reality it is one, and because only then can it be slow or absent. Things that merely follow from
a booking, such as messages to guests, read events and could become services tomorrow.

The audit `GET /api/v1/staff/consistency` compares every future counter with the reservations in one statement. With two databases this statement could not be written.

## Consequences

- One database is one place that can fail. A standby and a tested failover are part of the production picture ([03](../03-deployment.md)).
- When one database is no longer enough, the way out is to split by hotel, not by function: all rows of a stay belong to one hotel.

## When to choose differently

- When separate teams must release prices, search and booking on their own timetable, split search first: it already tolerates old data.
- When the inventory belongs to somebody else, such as a hotel chain's own system, the saga is unavoidable: hold there, pay, confirm there, and undo on failure.
