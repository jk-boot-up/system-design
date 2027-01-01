# 12 Security design

A scheduler is an attractive target: whoever may define jobs has code run on other machines, later, when nobody is watching.

## Who may do what

| Caller | Proves it with | May | May not |
|---|---|---|---|
| Job owner | client token of a tenant | define, run, cancel and see jobs of that tenant | see that another tenant's job exists: the answer is 404 |
| Worker | worker token | claim any task, extend and end it | define or read jobs |
| Operator | network position | health and metrics | |

Tokens come from the environment. The service keeps only SHA-256 hashes and compares them in constant time. It does not start without tokens or with tokens under 16 characters. In a company, replace the filter by signed tokens of the identity provider; it is one class (`AccessFilter`).

## Threats and answers

| Threat | Answer | What remains |
|---|---|---|
| **Code in a payload.** A job tells a worker to run a command. | Handlers are code in the worker. The payload is data; no handler here starts a process. | A careless new handler |
| **Requests to inside addresses** (server-side request forgery). A payload names `http://169.254.169.254/`. | The demo handler takes a resource *name*; the address is configuration. The network policy lets workers reach only the target. | |
| **A stolen worker token.** | It opens three calls. | All tenants' payloads can be read. Split workers and tokens by tenant or by handler when payloads are sensitive. |
| **Flooding.** One tenant defines ten thousand jobs for midnight. | A limit per tenant, a spread window, priorities. | No fair sharing between tenants yet; see [16](16-interview-guide.md). |
| **A cron expression that burns processor time.** | Bit masks, at most nine years of search, no regular expression on user input with backtracking. | |
| **Very long outages used against us.** A job of every second after a month off. | Counting stops at 100,000 and jumps to the last day. | |
| **Secrets in payloads.** | Payloads are not logged. | They are stored in plain text and shown to the tenant. Send the name of a secret, never the secret. |
| **SQL injection.** | Parameters everywhere; no user text in a statement. | |
| **The dashboard token in the address.** | It comes after `#`, which browsers do not send, and is removed from the address bar at once. | It is in the shell history of whoever typed it. It is a local demo token. |

## Containers

Both images run as user 10001. In the cluster the file system is read-only, privileges cannot grow, and all capabilities are dropped. The worker's network policy allows schedulers, targets and name lookup.

## Audit

Every attempt is kept with worker, token, time and outcome for seven days. Changes of definitions are **not** kept with their author. For a regulated company, add a history table that is written in the same transaction as the job.
