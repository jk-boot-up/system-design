# Specification

## 1. What is built

A text editor for several people at once. Everybody sees everybody's typing within a moment. Whoever loses the connection goes on typing, and when the connection is back the two versions become one, without a question and without a lost letter.

The hard part is not the sending. It is that two people change the same text at the same time, each looking at a version that the other has already changed, and that both must end with the same text.

## 2. What it must do

| Need | In this system |
|---|---|
| Type together | Every edit appears on your own screen at once and is sent in the background. It never waits for a server |
| Agree in the end | Two editors that have received the same edits show the same text, whatever the order in which the edits arrived |
| Keep what was meant | A word typed at one place stays one word, also when somebody else types at the same place |
| Work offline | Typing goes on without a connection; unsent edits also survive closing the page |
| Never store twice | An edit that is sent again after a lost answer is recognised and stored once |
| Undo | Takes back your own last edit and nobody else's |
| Show the others | Names and cursors of the people on the sheet; a cursor stays with its letter when text before it changes |
| Share | An owner gives others the right to write or to read, and can take it away while they are connected |
| Open quickly | A snapshot and the few updates since, not the whole history |

## 3. What it leaves out

- **Rich text.** Bold and headings need marks that span letters and rules for what happens at their edges. The interview guide says how they would be added.
- **Reading old versions.** The log is cut after a snapshot. Named versions would be copies of a snapshot that are never deleted.
- **Comments, suggestions, search, export.** Each is a system of its own on top of the same log.
- **Signing in.** A signed token stands in for an identity provider; the endpoint that hands out tokens is for this computer only.
- **Opening the page without a connection.** Unsent text survives, but the page itself is not stored in the browser. That needs a service worker.

## 4. Qualities

| Quality | Goal | Why this number |
|---|---|---|
| Own typing | On the screen in the same frame | People notice about 50 ms between key and letter |
| Receipt | 95 % of edits stored within 100 ms, inside one region | Below that, "not stored yet" never appears in normal use |
| Seen by others | 95 % within 200 ms, inside one region | A conversation over the text feels direct |
| Loss | An edit with a receipt survives the death of any one server | PostgreSQL has committed it before the receipt is sent |
| Availability | 99.9 % for opening and storing; typing goes on in every case | The client keeps what it cannot send |
| Size of a document | One million letters, 400,000 runs | Memory and time to open; beyond that a document should be split |
| People on one document | About 100 writers | The work grows with writers times readers; see [capacity](14-capacity-and-performance.md) |

## 5. Rules that always hold

These are checked by tests with thousands of random edits, not only claimed.

1. **Same updates, same text.** `ConvergenceTest` lets two to eight people type while the network delays, reorders and repeats.
2. **Names are for ever.** A letter is named by the site that typed it and a counter. No name is used twice, because a site belongs to one open editor and the server checks who owns it.
3. **The log has no gaps.** Update `n` of a document is visible only when `1` to `n − 1` are. Every server and every client therefore needs to remember only one number.
4. **What is in the log can be applied.** The server checks before storing that every letter an update refers to exists.
5. **A receipt means stored.** The answer goes out after the commit, never before.
6. **Nothing that travels between servers matters.** The message bus may lose everything; the database is asked every two seconds.

## 6. Architecture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>

The same algorithm runs in three places: in the browser (`fugue.js`), in each server that has the document open, and in tests that compare the two. The server needs the text to write snapshots, to hand the document to newcomers and to refuse edits that refer to nothing. It does not need it to decide who is right.

## 7. The document in one minute

Letters form a tree. Each new letter hangs on a neighbour: as the right child of the letter before it, or, if that one has a right child already, as the left child of the letter after it. Reading a node means: left children, the letter, right children. Children with the same parent stand in the order of their names.

Nothing is ever moved or taken out of the tree. A deleted letter loses its text and keeps its place. So the tree is a set that only grows, and two sets with the same members are the same tree, however they were filled. That is the whole proof idea; the rest is making it small and fast.

Small and fast means: letters that were typed one after another are stored as one run. A run is cut only when somebody types in its middle, and tombstones that belong together are joined again.

## 8. What can go wrong, and what happens

| Failure | What people notice | What the system does |
|---|---|---|
| Connection lost | "offline, still writing" | Edits wait in the page and in the browser's storage |
| Server dies | About half a second to a few seconds offline | The client goes to another server and says how far it has read |
| Answer lost after the commit | Nothing | The edit comes again, its counter shows that it is stored |
| Database away | "not stored yet" counts up | Servers ask clients to send again; reading what is open goes on |
| Redis away | Others see edits up to two seconds later | Servers find new updates by looking at the database |
| Snapshot damaged | Nothing | The checksum shows it; the older snapshot and the log since are used |
| Client too slow | A short reconnect | The server cuts it off and it catches up from its number |

## 9. How it is judged

`./run.sh test` for the algorithm and the failures, `./run.sh demo` for the story on the running stack, `./run.sh load` for the numbers. [STATUS](../STATUS.md) says which of these have really been run and with what result.
