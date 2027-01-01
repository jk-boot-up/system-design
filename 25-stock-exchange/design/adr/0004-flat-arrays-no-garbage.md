# Flat arrays, no garbage

## Context

A Java program that creates objects has to clean them up. A pause of 20 ms is nothing for a web page. For an exchange it means that every order in these 20 ms is
late, and that quotes in the book are 20 ms old while the rest of the world has moved on.

## Options

| Option | What it costs |
|---|---|
| Collections of the JDK (`TreeMap`, `LinkedHashMap`, `HashMap`) | Short, clear code. Each order makes several objects. Here: 1.15 million commands a second and 374 bytes for each command |
| Collections with a low-pause collector such as ZGC | Pauses below a millisecond, but the collector needs memory and processor time beside the engine, and pointers still lead all over the heap |
| **Arrays that are made once at the start** | Fixed limits for orders, accounts and prices. Code that looks like C. Here: 6.3 million commands a second and 0 bytes for each command |
| Another language without a collector | No pauses by design, but also no memory safety or a second language for the team |

## Decision

An open order is a slot number in parallel arrays. `next` and `prev` link the orders of one price into a queue. A price is an index into an array of levels, and
a bitmap of three stages finds the best price with at most three instructions of the kind "highest set bit". Order ids are looked up in a hash table made of two flat arrays.

The test `tradingMakesNoGarbage` counts the bytes that one thread allocates while it applies 100,000 commands and fails above 1,000 bytes in total. The plain
version with collections is kept in the tests: random streams go through both, and every event must be equal. So the fast code is checked by code that is easy to believe.

## Consequences

- The limits are explicit: 524,288 open orders, 10,000 accounts, prices from 0.01 to 655.35 in steps of a cent. A full pool refuses new orders with `BOOK_FULL`.
- All memory is touched at the start (`AlwaysPreTouch`), so nothing is slow the first time.
- The serial collector is enough: during trading it has nothing to do. The network and admin code still makes a little garbage, away from the engine thread.
- A price range that is wider than the array needs another structure, or a window of prices that moves with the market.

## When to choose differently

Almost always. In a normal service, clear code is worth more than microseconds. Start with the collections, measure, and replace only what the measurement points at. If prices are
spread widely with few orders, a balanced tree or a sorted array of levels uses less memory than a slot for each cent.
