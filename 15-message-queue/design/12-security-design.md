# 12 Security

A message queue sees the data of everybody. Whoever controls it can read, forge and delete events of all services at once.

## Who may do what

| Secret | Held by | Allows |
|---|---|---|
| client secret | producers, consumers, tools | read and write ordinary topics, create topics, use groups |
| cluster secret | brokers and controller | also: copy partitions, send heartbeats, change in-sync sets |
| admin token | operators | create topics over HTTP |

The process does not start when a secret is missing, shorter than 16 characters, or when the first two are equal. There is no default value.

**How a connection proves it.** The server sends 32 random bytes. The client answers with HMAC-SHA-256 over its role and these bytes. The secret itself never travels, a recorded answer is useless on the
next connection, and a client that knows only the client secret cannot call itself a broker. The comparison takes the same time for right and wrong answers. After a wrong answer the server closes the
connection.

**What this does not give.** There is one client secret, so a producer of `orders` can also read `salaries`. A larger installation needs an identity per application and a list of who may read and write which topic.
The place for it is `Broker.handle`, where the role is already known.

## Threats

| Threat | Defence | Test |
|---|---|---|
| a stranger connects | nothing is answered before the proof | `nothingIsAnsweredBeforeTheProof` |
| a client pretends to be a follower, to read internal topics or to push the high watermark | requests of the cluster need the cluster secret | `aClientMayNotUseRequestsOfTheCluster` |
| one frame of 2 GB | the length is checked before memory is taken | `garbageAndGiantFramesEndTheConnectionAndNothingElse` |
| thousands of clients send at once | all request buffers together have a limit (64 MB); then the server stops reading and TCP slows the clients down | the same test checks that every byte is given back |
| a small batch that unpacks to gigabytes | the broker never unpacks; the consumer stops at 64 MB | `aBombIsNotUnpacked` |
| a topic named `../../etc` | names are checked against a short list of characters | `topicsAreCheckedAndNotCreatedTwice` |
| a message from the year 2099, so that its segment is never deleted | more than one hour ahead is refused | none; read in `Broker.produce` |
| a batch with a correct checksum but nonsense inside | the broker does not notice; the consumer stops at this message with an error | see below |
| listening on the wire | **not covered**: use TLS from a service mesh, or a private network | none |

**The poisoned batch.** The broker checks sizes and checksum, not each message, because looking inside would cost the zero-copy path. A client with the secret can therefore store a batch that no consumer can read.
The consumer throws an exception that names topic and partition; the operator moves the group's position past it ([runbook](15-runbooks.md)). Clients that are trusted less need a validating broker, at the price of processor time.

## Data

- **At rest** the messages lie in plain files. Use encrypted volumes.
- **Personal data** in an append-only log cannot be deleted one by one. Three ways out: keep the topic only for a short time; put only an identifier into the message; or encrypt each person's data with
  their own key and delete the key.
- **Logs** of the broker contain addresses, topic names and offsets, never keys or values.

## Containers

User 10001, read-only root file system (Kubernetes), no added privileges, a policy that lets only brokers reach the controller and only monitoring read the metrics.
