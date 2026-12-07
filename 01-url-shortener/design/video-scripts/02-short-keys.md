# 2. Making short keys: id blocks, scrambling, Base62

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0002](../adr/0002-key-allocation.md), [ADR 0006](../adr/0006-api-conventions.md), code `url/key/BlockAllocator.java`, `KeyScrambler.java`, `Base62.java`. The example keys below were computed with the code's constants.
Acronyms spelled out: Base62 (base sixty-two), SQL, ID (I D).

## Scene 1: Opening (15 s)
**On screen:** title "Making short keys".
**Narration:** This video is presented by Jayasekhar Konduru. Every short link needs a key, like zero one L Y seven V L. It must be short, it must never repeat, and it must not be guessable. Let us see how the code does that.

## Scene 2: Three ideas that fail (90 s)
**On screen:** three crossed-out options. RANDOM 7 CHARACTERS: collisions, retry loop. HASH OF THE URL: collisions, same URL gives same key. COUNTER PER LINK: a database round trip on every create.
**Narration:** First idea: choose seven random characters. It works at first. But as the table fills, collisions become likely, and you need a retry loop. [pause] Second idea: hash the web address. Two different addresses can collide, and the same address always gets the same key, which may not be wanted. [pause] Third idea: one central counter, asked for on every create. That is a database round trip for every link. [pause] The chosen design takes the good part of the counter, and removes its cost.

## Scene 3: Step one, leased blocks of ids (100 s)
**On screen:** left box INPUT: a database sequence `key_block_seq`, step 10,000. Middle: url-service instance A holds ids 0 to 9,999; instance B holds 10,000 to 19,999. Right box RESULT: `nextId()` returns 10000, 10001, 10002 with no database call.
**Narration:** Each url-service instance asks the database for a block of ten thousand ids, in one call to a sequence. Instance A gets zero to nine thousand nine hundred ninety nine. Instance B gets ten thousand to nineteen thousand nine hundred ninety nine. [pause] Then the instance hands out ids from memory. No database call for each link. When the block is used up, it asks for the next one. [pause] If an instance crashes, the rest of its block is lost. That only leaves gaps in the ids. Gaps do no harm.

## Scene 4: Step two, scrambling (130 s)
**On screen:** INPUT column: ids 0, 1, 2, 3. Formula box: `key number = (id × 1,999,999,973 + 1,234,567,891) mod 62⁷`. RESULT column: the numbers, then the keys: `01LY7VL`, `03WturQ`, `05iFiDV`, `07tbVZa`.
**Narration:** Ids from a counter are in order. If we used them directly, anyone could guess the next link. So each id is scrambled. [pause] Here is the input. The ids zero, one, two and three. [pause] The formula is simple. Multiply the id by one billion nine hundred ninety nine million nine hundred ninety nine thousand nine hundred seventy three. Add one billion two hundred thirty four million five hundred sixty seven thousand eight hundred ninety one. Then take the remainder after dividing by sixty two to the seventh power. [pause] Here is the result. The keys are zero one L Y seven V L, zero three W t u r Q, zero five i F i D V, and zero seven t b V Z a. Consecutive ids give keys that look unrelated, at least to a casual eye.

## Scene 5: Why it never collides (90 s)
**On screen:** a picture of 62⁷ slots on a ring; each id lands on a different slot. Text: "the multiplier is odd and has no factor of 31, so it shares no factor with 62⁷ = 2⁷ × 31⁷: the map is one-to-one".
**Narration:** Why can two ids never give the same key? The multiplier shares no factor with sixty two to the seventh power. Sixty two is two times thirty one. The multiplier is odd and is not a multiple of thirty one. [pause] That makes the map one to one, on all three and a half trillion slots. Two different ids always land on different keys. So there is no collision to handle, and no retry loop. [pause] An honest note: the multiplier is a constant in the source code. This hides the order. It is not a secret, and it is not cryptography.

## Scene 6: Step three, Base62 (70 s)
**On screen:** INPUT: scrambled number for id 10,000. RESULT: `g8F2mtn`. Alphabet strip: `0-9`, `A-Z`, `a-z`.
**Narration:** The last step turns the number into text. Base sixty two uses the digits, then the capital letters, then the small letters. The number is written with exactly seven characters, padded with zeros on the left, so every generated key has the same length. For id ten thousand, the first id of the second block, the key is g eight F two m t n.

## Scene 7: Custom aliases cannot clash (80 s)
**On screen:** two boxes. GENERATED KEYS: letters and digits only. CUSTOM ALIASES: 3 to 32 characters from `A-Za-z0-9_-`; if exactly seven long, must contain `-` or `_`.
**Narration:** Users may choose their own alias, from three to thirty two characters. How do we stop an alias from matching a generated key? A rule: a seven character alias must contain a dash or an underscore. Generated keys never contain them. So the two spaces are separate, and nothing needs to be cross checked. [pause] Aliases and generated keys share one column, and the primary key rejects a taken alias with a four zero nine.

## Scene 8: Closing (20 s)
**On screen:** the three steps in a row: block, scramble, Base62.
**Narration:** Blocks keep the database cheap. The scrambler hides the order and prevents collisions. Base sixty two keeps the key short. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
