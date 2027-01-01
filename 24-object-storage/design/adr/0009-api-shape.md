# The shape of S3, with real signatures and JSON

Status: accepted

## Context

Everybody knows the S3 interface: buckets, keys, verbs, ETags, multipart uploads. A full copy has several hundred operations and answers in XML. We need the part that shows the design,
and a way to sign requests that does not send a password.

## Options

| Option | Tools that work at once | Work | Honest? |
|---|---|---|---|
| Own interface with bearer tokens | none | small | yes |
| Complete S3 | all S3 clients | huge; subtle details in XML and chunked signatures | only if every detail is right |
| **Paths, verbs, headers, codes and signature 4 of S3; answers in JSON** | curl with `--aws-sigv4` | medium | yes, if it says that it is not S3 |

## Decision

The third. Paths and headers are those of S3 (`PUT /bucket/key`, `?uploads`, `?partNumber=…&uploadId=…`, `Range`, `If-None-Match: *`, `x-amz-meta-*`). Errors are problem details (RFC 9457) with the
S3 code in the field `code`. `SigV4` implements signature version 4 for headers and for links, and is tested against curl in the smoke test.

Not supported, and answered with a clear error: signatures per chunk (the AWS libraries use them for uploads over plain HTTP), XML, access control lists, copy on the server.

## Consequences

- A signature covers method, path, query, host and time. A stolen request works for at most 15 minutes and only for the same operation.
- The gateway must know the secrets, because both sides compute the same key. They come from a secret store and are never logged.
- Libraries for S3 cannot read the listings, because they expect XML.

## When to choose differently

- **If customers bring their own S3 tools:** implement XML and chunk signatures, and run a public conformance suite against it.
- **For internal services only:** mutual TLS with a service identity is simpler and has no shared secrets.
