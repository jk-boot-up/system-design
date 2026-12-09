# 2. HLS: segments, playlists, master playlist last

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0002](../adr/0002-hls-segments-on-object-storage.md), [ADR 0004](../adr/0004-master-playlist-last.md), `core/MasterPlaylist.java`, `core/Ffmpeg.java`, `service/TranscodeWorker.java`, `api/VideoController.java`. The master playlist below is what `MasterPlaylist.build` produces for a 1280×720 source.
Acronyms spelled out: HLS, HTTP, DASH (dynamic adaptive streaming over H T T P), CDN, GOP (group of pictures).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Streaming sounds special. In H L S, it is ordinary files, fetched with ordinary requests. That is why it scales.

## Scene 2: Why H L S (70 s)
**On screen:** HLS: plain HTTP, works with any CDN, every player, Apple devices. DASH: equivalent, but not Apple.
**Narration:** H L S sends a video as many small files over H T T P. Any web cache can hold them. Any player understands them. D A S H is similar, but H L S also covers Apple devices, so this system uses it.

## Scene 3: Segments (100 s)
**On screen:** INPUT: a 90 second video. Segment length 4 s → 23 segments `seg_00000.ts` … `seg_00022.ts` (22 full, the last 2 s) per rendition. A keyframe every 2 s, the same instant in every rendition.
**Narration:** Here is the input. A video ninety seconds long. [pause] Each rendition is cut into segments of four seconds. Ninety divided by four is twenty two and a half, so twenty three segments, the last one half length. [pause] There is one detail that matters. A keyframe is placed exactly every two seconds, in every rendition, with no extra keyframes. So the cuts fall at the same instants in all renditions. That is what lets a player move from one quality to another at a segment boundary, with no glitch.

## Scene 4: Two kinds of playlist (100 s)
**On screen:** MASTER `master.m3u8` for a 720p source:
`#EXT-X-STREAM-INF:BANDWIDTH=510400,AVERAGE-BANDWIDTH=464000,RESOLUTION=426x240,…,NAME="240p"` → `240p/index.m3u8`; 360p: 985,600; 480p: 1,677,600; 720p: 3,220,800. MEDIA `720p/index.m3u8`: lists `seg_00000.ts` … in order.
**Narration:** There are two kinds of playlist. The master playlist lists the renditions. Each entry has the peak bandwidth, the average, the picture size, and the address of the media playlist. The entries are sorted from the lowest bandwidth up. For a seven twenty p source: five hundred ten thousand for two forty p, then nine hundred eighty five thousand, then one million six hundred seventy seven thousand, then three million two hundred twenty thousand. [pause] The media playlist belongs to one rendition. It lists its segments in order. It is a video on demand playlist, complete, with an end marker.

## Scene 5: The master goes last (120 s)
**On screen:** upload order: 240p files → 360p files → 480p files → 720p files → poster → `master.m3u8` → row set to READY. Without this order: a player fetches the master, then a rendition that is not uploaded yet → error.
**Narration:** Object storage shows a file the instant it is written. So the order of writing matters. Here is the problem. If the master playlist were written first, a player could fetch it, choose seven twenty p, and ask for a playlist that is not uploaded yet. It would fail. [pause] So the worker writes every rendition first, then the poster. The master playlist is the very last file. Its existence means everything else is complete. Only after that does the video row change to ready. [pause] Playback checks the ready state too. So there are two gates, and both must be open.

## Scene 6: Safe replays (60 s)
**On screen:** at the start of a job: delete everything under `hls/{id}/`.
**Narration:** One more rule. At the start of every attempt, the worker deletes everything under that video's folder. A failed earlier attempt may have left half the files. The output of two attempts is never mixed.

## Scene 7: Serving (80 s)
**On screen:** `GET /api/v1/play/{id}/master.m3u8` → `application/vnd.apple.mpegurl`, `Cache-Control: public, max-age=300`. Segment → `video/mp2t`, `Cache-Control: public, max-age=31536000, immutable`. Not READY → 404. A path outside the allowed names → 404.
**Narration:** The node serves these files, and sets the headers. Playlists are cached for five minutes. Segments are cached for a year, and marked immutable, since they never change. If the video is not ready, the answer is four zero four. Only the known file names are served. A request cannot wander through the bucket. [pause] The node stays in the path, even though a real C D N could read the bucket directly, to keep these two checks.

## Scene 8: Closing (15 s)
**Narration:** Small files, written in the right order. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
