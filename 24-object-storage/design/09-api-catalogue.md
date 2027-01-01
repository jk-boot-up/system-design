# API catalogue

Paths, verbs and headers follow S3; answers are JSON ([decision](adr/0009-api-shape.md)). Every request is signed with signature version 4, for the service `s3` and any region:

```
curl --aws-sigv4 "aws:amz:us-east-1:s3" --user demo:demo-secret-only-for-local-use -T photo.jpg http://localhost:21401/holiday/photo.jpg
```

## Buckets

| Request | Answer |
|---|---|
| `GET /` | the caller's buckets |
| `PUT /{bucket}` | 200; repeating is harmless. `?versioning=enabled` keeps old versions |
| `DELETE /{bucket}` | 204; 409 `BucketNotEmpty` |
| `GET /{bucket}?prefix=&delimiter=&after=&limit=` | objects and common prefixes in byte order; `nextAfter` is the `after` of the next page, null at the end |
| `GET /{bucket}?events&after=&limit=` | [change feed](10-event-catalogue.md) |

## Objects

| Request | Answer |
|---|---|
| `PUT /{bucket}/{key}` | 200, `ETag`, `x-amz-version-id` |
| `GET /{bucket}/{key}` | 200; with `Range` 206 or 416; `?versionId=` for an old version |
| `HEAD /{bucket}/{key}` | the headers only |
| `GET /{bucket}/{key}?versions` | all versions, the newest first |
| `DELETE /{bucket}/{key}` | 204, also when it was not there. In a bucket with versions it adds a marker; `?versionId=` removes one version for good |
| `POST /{bucket}/{key}?presign&expires=300&method=GET` | a link that works without an account |

Headers of a PUT: `Content-Type`; `Content-MD5` and `x-amz-content-sha256` are checked against the body; `x-amz-meta-*` come back on GET; `If-None-Match: *` creates only; `If-Match: "etag"` replaces only that
version; `Idempotency-Key` makes a repeated PUT return the version of the first.

## Upload in parts

| Request | Answer |
|---|---|
| `POST /{bucket}/{key}?uploads` | `uploadId` |
| `PUT /{bucket}/{key}?partNumber=1&uploadId=…` | `ETag` of the part. 1 to 10,000; all but the last at least 5 MiB |
| `GET /{bucket}/{key}?uploadId=…` | the parts so far; so a client can go on after a crash |
| `POST /{bucket}/{key}?uploadId=…` with `{"parts":[{"partNumber":1,"etag":"…"}]}` | the object; repeating returns the same one |
| `DELETE /{bucket}/{key}?uploadId=…` | 204, everything is cleaned up |

## Administration

Only for keys marked `admin`.

| Request | Answer |
|---|---|
| `GET /_admin/nodes` | state, zone and fill level of each node |
| `GET /_admin/layout?bucket=&key=` | where each shard of an object lies |
| `GET /_admin/repairs` | waiting tasks, and what the weakest stripe can still lose |
| `POST /_admin/run/scrub`, `/_admin/run/compact` | run now on all nodes, with their reports |
| `POST /_admin/audit` | checked, missing, orphans, and the nodes that could not be asked |
| `POST /_admin/nodes/{id}/drain?on=true` | how many shards will move |
| `GET /_admin/durability?annualFailureRate=0.02&repairHours=6` | the model for several schemes |

## Errors

Problem details (RFC 9457), type `application/problem+json`, with `code` as in S3:

| Status | Codes |
|---|---|
| 400 | `BadDigest`, `IncompleteBody`, `InvalidArgument`, `InvalidBucketName`, `InvalidPart`, `InvalidPartOrder`, `EntityTooSmall`, `KeyTooLongError` |
| 403 | `AccessDenied`, `SignatureDoesNotMatch`, `RequestTimeTooSkewed` |
| 404 | `NoSuchBucket`, `NoSuchKey`, `NoSuchVersion`, `NoSuchUpload` |
| 409, 412, 416 | `BucketAlreadyExists`, `BucketNotEmpty`; `PreconditionFailed`; `InvalidRange` |
| 413 | `EntityTooLarge` |
| 503 | `SlowDown` (buffers full), `ServiceUnavailable` (too few nodes, or no database), with `Retry-After` |

## Between gateway and node

A small inner interface with a shared token, described at the top of `StorageNode.java`. A storage node answers 404 for a missing shard, 422 for a damaged one, 409 for other content under a used name, and 507 when it is full.
