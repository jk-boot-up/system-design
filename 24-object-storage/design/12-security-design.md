# Security

## Who is who

A caller has an access key and a secret. The secret never travels: both sides compute a signature over method, path, query, host, time and hash of the body. The gateway compares in constant time and does the same work for unknown
keys, so the answer time does not reveal which keys exist. A signature older than 15 minutes is refused.

Each bucket has one owner. Only keys of this owner, and administrators, may use it. A stranger gets 403. There are no public buckets: to share an object, the owner makes a link.

**Links** contain a signature for one method, one object and one end time. Changing any part, the end time included, breaks the signature. A link cannot be called back before it ends, except by changing the key. So keep the life short.

## Threats and answers

| Threat | Answer |
|---|---|
| Someone listens on the network | TLS at the load balancer in production; the local stack is plain HTTP on 127.0.0.1 |
| A stolen request is repeated | works for at most 15 minutes, for the same operation only |
| A key with `..` or an encoded trick reaches another object | keys with `.` or `..` as a part are refused; object names never become file names: shards are named by random ids |
| An uploaded web page runs in the name of the site | `X-Content-Type-Options: nosniff`; serve user content from a domain of its own |
| The body is changed on the way | `x-amz-content-sha256` is part of the signature and compared with the body |
| Somebody calls a storage node directly | shared token and a network policy: only gateways may connect. Next step: mutual TLS, so that a leaked token is not enough |
| A flood of large uploads | the memory budget answers 503 before memory is exhausted, and it also counts what slow clients have not received yet; limits per customer belong to the edge |
| Slow clients hold buffers | the connection timeout of 20 s ends silent ones; a slow but steady client can still hold a stripe. A proxy that buffers helps |
| A disk is stolen or sold | shards are not encrypted here. In production encrypt the disks, or each object with its own key |
| Someone deletes everything with a valid key | versions keep the data; the right to remove versions should be a separate key. The code does not separate them yet |

## Secrets

`OBJECTS_KEYS`, `OBJECTS_NODE_TOKEN` and the database password come from the environment, in Kubernetes from a secret. The gateway does not start without a node token or with a secret of fewer than 16 characters. The values in the compose
file are for this computer only and say so in their names.

## Containers

They run as user 10001. In Kubernetes the root file system is read-only, all capabilities are dropped, and storage nodes may not open any connection. Management endpoints have their own port, which the edge does not forward.
