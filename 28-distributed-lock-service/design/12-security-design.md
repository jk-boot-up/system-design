# 12 Security

## What is worth attacking

Whoever can take or release locks can stop other people's work or let two of them run into each other. Whoever can speak as a node can rewrite the
table. The locks themselves hold no secrets, but their names tell what a company does at night.

## Threats and answers

| Threat | Answer here | What remains |
|---|---|---|
| A stranger sends requests | Every request needs a token; only a SHA-256 hash of each stays in memory | Tokens are fixed settings. A new one needs a rolling restart |
| A client touches another team's locks | Each token has a prefix, checked for taking, looking, listing and watching | Prefixes must end with `/`, or `bill` also opens `billing` |
| A client uses another client's session | The session belongs to the client name that opened it, and this is checked inside the table. Session ids never appear in answers or logs | Two programs with the same token can harm each other if they share an id |
| A stranger speaks as a node | The receiving node sends 16 random bytes; the caller must answer with an HMAC over them and both node numbers, using the shared secret | Only the start of the connection is checked. Later bytes are neither encrypted nor signed |
| A recorded greeting is played again | The random bytes are new each time | |
| A false release | A release needs session id *and* present token | |
| One client fills the memory | Limits on sessions, locks per session, waiters, names and bodies | There is no limit per client yet, only for all together |
| One client holds a lock for ever | The lease ends only if it stops renewing. A client that renews may keep it | Visible in `GET /v1/locks`. By design: the service cannot know what is too long |

## In production, in addition

1. **Encryption with certificates on both sides** for both ports, by a service mesh or a small proxy next to each node. Without it, use the service only in a
   network whose members you trust: tokens and session ids travel in the clear.
2. **Network rules.** `networkpolicy.yaml` admits only lock nodes to the port between nodes, and only marked namespaces to the HTTP port.
3. **Secrets** come from the platform. The node does not start without them, and there are no default values in the code. The values in `compose.yaml` are for
   127.0.0.1 only.
4. **The container** runs without root, with a read-only file system and without any extra rights.

## The open pages

`/v1/status`, `/metrics` and `/` need no token, so that monitoring stays simple. They show counts and positions, and no names of locks or clients. If that
is still too much, block them at the edge.

## A fence is not a guard

A fencing token is a number that anybody can invent. It protects against *mistakes* of honest clients. A malicious client could write to the store with
token 9,000,000,000 and shut out everyone after it. Who may write to the store is a question for the store's own access rights.
