# 1. The encoding ladder and no upscaling

Length: about 6 minutes (about 780 words). Checked against: [ADR 0003](../adr/0003-fixed-ladder-no-upscale.md), `core/Ladder.java`, `core/Ffmpeg.java`. Sizes and bandwidths are computed with the code's formulas.
Acronyms spelled out: kbps (kilobits per second), H.264 (H dot two six four), AAC (A A C).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. One video file cannot suit every viewer. A phone on a weak signal and a television on fibre need different files. The answer is a ladder of qualities.

## Scene 2: The five rungs (90 s)
**On screen:** table. 240p: video 400, audio 64 kbps. 360p: 800, 96. 480p: 1,400, 128. 720p: 2,800, 128. 1080p: 5,000, 192. Note: named by the short side of the picture.
**Narration:** There are five rungs. Each has a name, a video rate and an audio rate. Two forty p uses four hundred kilobits a second of video, and sixty four of audio. Up to ten eighty p, with five thousand of video and a hundred ninety two of audio. [pause] The name is the length of the short side of the picture. So a phone video held upright gets the same ladder as a landscape one.

## Scene 3: Never upscale (110 s)
**On screen:** INPUT: three sources. 1920×1080 → 240p, 360p, 480p, 720p, 1080p. 854×480 → 240p, 360p, 480p. 320×200 → 240p only (384×240).
**Narration:** Here is the input. Three sources. [pause] A full H D source, nineteen twenty by ten eighty, gets all five rungs. [pause] A source of eight fifty four by four eighty gets three. Making a seven twenty p copy of it would cost storage and bandwidth, and look no better. [pause] A tiny source, three twenty by two hundred, is smaller than every rung. The lowest rung is always kept, so every video can play on a bad connection. Here, that rung is made at three eighty four by two forty, which is a small upscale, and the one exception.

## Scene 4: Sizes and even numbers (80 s)
**On screen:** INPUT: portrait 1080×1920. RESULT: 240p → 240×426 (426.67 rounded, made even). Rule: H.264 needs even width and height.
**Narration:** The size of each rendition keeps the shape of the source. Take an upright video, ten eighty by nineteen twenty. The two forty p rung is two forty wide, and four twenty six high. The exact value is four twenty six point six seven, which is rounded, and then made even, because the video format needs even sizes.

## Scene 5: Bandwidth in the master playlist (90 s)
**On screen:** INPUT: 720p rung. AVERAGE-BANDWIDTH = (2,800 + 128) × 1,000 = 2,928,000. BANDWIDTH (peak) = average × 1.1 = 3,220,800. RESULT: the player compares these with its measured speed.
**Narration:** The player needs to know how fast each rung is. Here is the input. The seven twenty p rung. The average is the video plus the audio rate, two thousand nine hundred twenty eight kilobits, which is two million nine hundred twenty eight thousand bits a second. [pause] The peak is ten percent higher, three million two hundred twenty thousand eight hundred. That is the bandwidth the player is told to expect. [pause] The encoder is also told to keep to that peak, so the file honours what the playlist promises.

## Scene 6: Storage cost (60 s)
**On screen:** all five rungs: video 10,400 + audio 608 = 11,008 kbit/s ≈ 4.95 GB per hour of video. 10,000 hours uploaded a day ≈ 49 TB a day.
**Narration:** The cost of a ladder is storage. All five rungs together are about eleven megabits a second. That is about five gigabytes for each hour of a full H D source. Ten thousand hours uploaded in a day is about forty nine terabytes. That needs tiering and retention rules, which are listed as open items.

## Scene 7: What a better ladder would be (30 s)
**On screen:** per-title encoding saves 20 to 40 %: open item.
**Narration:** A better ladder is chosen for each video, since a cartoon needs fewer bits than a football match. That saves a fifth to two fifths of the bits, but needs analysis passes. It is an open item.

## Scene 8: Closing (15 s)
**Narration:** A fixed ladder, never bigger than the source. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
