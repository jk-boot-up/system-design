# 0003 Separate redirect-service
**Status:** accepted. **Context:** 100:1 read/write with different SLOs. **Decision:** two services; redirect-service has read-only database access and its own deployment and scaling. **Consequences:** the `links` schema is a shared contract; changes are additive and versioned.
