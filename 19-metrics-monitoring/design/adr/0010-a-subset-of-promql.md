# 0010 A subset of PromQL as the query language

## Context

People and alert rules need a language for rates, sums over labels and quantiles. The language will be in dashboards and rules for years; it is harder to replace than the store below it.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| SQL | everybody knows it | a rate over a counter with restarts is a window function over a window function; forty characters become twelve lines |
| A language of our own | exactly what we want | nobody knows it, no tool speaks it, and no other implementation can tell us that an answer is wrong |
| A JSON query object | easy to parse | nobody can write it at three in the morning |
| A subset of PromQL with the same meaning | known; Grafana can use it; a real Prometheus can check us | we inherit its rough edges: stretching at the window edges, names that disappear |

## Decision

The subset in `Parser`: selectors with four kinds of matcher, ranges, `offset`, 14 functions, 8 aggregations, arithmetic, comparison and set operators with `on` and `ignoring`.

`PrometheusYardstickIT` loads the same samples, with restarts and gaps, into Prometheus 3.15.1 and compares @PROMQ@ queries, @PROMN@ numbers in all. They agree to nine digits.

## Consequences

- `rate` stretches the growth to the edges of the window, as Prometheus does. A counter of whole numbers can therefore show an increase of 51.6.
- Not supported: `group_left`, subqueries, `@`, regular expressions on names of functions, native histograms. The parser says so with the position of the mistake.
- An ambiguous match is an error and never a guess.

## When to choose differently

SQL, when the samples live in an SQL store anyway and analysts are the main users.
