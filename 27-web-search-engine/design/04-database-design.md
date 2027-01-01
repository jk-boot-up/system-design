# Data design

There are two stores with opposite jobs. PostgreSQL keeps the truth and is asked rarely; the segment files hold the same pages in the form that answers questions, and can be
thrown away.

## The page log in PostgreSQL

```mermaid
erDiagram
  shard_head ||--o{ page : "gives numbers to"
  page ||--o| page_rank : "has"
  rank_run ||--o{ page_rank : "made"
  shard_head {
    int shard PK
    bigint sequence "last number given out"
  }
  page {
    bigint page_id PK "63-bit hash of the address"
    int shard FK
    bigint sequence "number of the last change"
    text url UK
    text title
    text body
    bigint_array links "ids of the targets"
    bigint crawled_at "milliseconds"
    boolean deleted
  }
  page_rank {
    bigint page_id PK
    int shard
    double rank "1 is average"
  }
  rank_run {
    bigserial version PK
    int pages
    int links
    int rounds
  }
```

**One row per page, not one row per change.** A change overwrites the row and gives it a new number. A reader that asks for numbers above *n* gets the latest state of
everything that changed since. The table is a log that has compacted itself: it never holds more rows than there are pages.

**The number comes from a row lock, not from a database sequence.** A sequence gives 7 to one writer and 8 to another; if 8 commits first, a reader takes it, remembers 8 and never sees 7.
`UPDATE shard_head SET sequence = sequence + 1 … RETURNING sequence` holds the row until the commit, so numbers appear in the order in which they become visible. The price: the
writers of one shard wait for each other. The test `theLogNeverHidesALateCommit` runs six writers against a reader.

**A deletion stays as a row** without text. A copy that was away learns of it, and an old crawl that arrives late does not bring the page back.

**Conflicts are decided by `crawled_at`.** A message that arrives twice, or late, has a crawl time that is not newer than the stored one and changes nothing.

| Question | Index |
|---|---|
| changes of a shard after *n* | unique `(shard, sequence)`, read in order |
| one page by id | primary key |
| ranks of a shard | `(shard, page_id)`, already sorted for the binary search of the leaf |

## The segment file

A segment is written once and never changed. Its parts, in the order of the file:

| Part | Content | Kept in memory? |
|---|---|---|
| Header | magic number, version, counts, where each part begins | yes |
| Postings | for each word: blocks of 128 page numbers and frequencies, packed with as many bits as the largest value of the block needs; the last, shorter block as variable-length bytes | no |
| Skip entries | 20 bytes for each block: last page, position of the block, position of its word positions, largest frequency, shortest page | no |
| Word positions | for each word and page: how many, then the gaps | no |
| Dictionary | sorted words; each stores only what differs from the word before | yes |
| Pages | id, length in words, 64-bit fingerprint, where the text begins | yes |
| Texts | address, title and text, compressed page by page | no |
| Checksum | CRC-32 of everything before | checked when the file is opened |

"No" means: read through a memory-mapped file, so the operating system decides what stays in memory. The heap of the program stays small and its garbage collector never looks at
the postings.

**Page numbers inside a segment are small** (0, 1, 2 …), not the 63-bit ids. Gaps between small numbers in order are smaller still. For a word that is in almost every page most gaps are 0
after subtracting one, and a block of 128 zeros costs only its width byte.

## The commit

```mermaid
flowchart LR
  a[write new segment files<br>force to disk] --> b[write manifest.new<br>force to disk] --> c[rename to manifest<br>atomic] --> d[force the directory] --> e[delete files that<br>no manifest names]
```

The manifest names the segments, their deleted pages, and the number up to which the log is contained. A crash before the rename leaves the old manifest valid; a crash after it leaves
useless files that the next start removes. Because the number and the files change together, a leaf never skips a change and never has to guess.
