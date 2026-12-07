# url-service

Write path of the URL shortener: validates and normalises targets, allocates short keys, stores links, answers lookups and deletes.

Java 25 · Spring Boot 4.2 · PostgreSQL 19 (Flyway, `JdbcClient`) · Actuator + Prometheus.

## API

See the [API catalogue](../../design/09-api-catalogue.md). Quick tour:

```
curl -s -X POST localhost:19080/api/v1/links -H 'Content-Type: application/json' \
     -H 'Idempotency-Key: 0123456789abcdef' -d '{"target":"https://example.com/some/long/path"}'
# 201 {"key":"…","shortUrl":"http://localhost:19081/…","deleteToken":"…"}

curl -s localhost:19080/api/v1/links/<key>
curl -s -X DELETE localhost:19080/api/v1/links/<key> -H 'Authorization: Bearer <deleteToken>'
```

## Layout

| Package (`com.jkbootup.urlshortener.url`) | Contents |
|---|---|
| `key` | `Base62`, `KeyScrambler` (bijection on 62⁷, ADR 0002), `BlockAllocator` (one `nextval` per 10,000 ids) |
| `link` | `LinkService` (rules), `LinkRepository` (SQL), `UrlNormalizer`, `AliasPolicy`, `StoredLink`, domain exceptions |
| `api` | `LinkController`, request and response records, `ApiExceptionHandler` (RFC 9457) |
| `config` | `ShortenerProperties`, beans, startup check that the sequence step equals `shortener.key-block-size` |

Configuration (environment): `DB_URL`, `DB_USER`, `DB_PASSWORD`, `BASE_URL` (public origin of the redirect service), `OWN_HOSTS`.

## Build and test

```
./gradlew test                       # unit tests (no Docker)
./gradlew test -PwithContainers      # adds the PostgreSQL integration tests (needs Docker)
```
