# 0005 Click counting is asynchronous
**Status:** accepted. **Decision:** redirect-service publishes to Kafka after answering, never waits, drops on failure and counts drops. **Consequence:** counts are eventually consistent and may undercount slightly; redirect latency and availability do not depend on analytics.
