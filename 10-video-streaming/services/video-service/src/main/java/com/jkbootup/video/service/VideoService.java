package com.jkbootup.video.service;

import com.jkbootup.video.VideoProperties;
import com.jkbootup.video.storage.BlobStore;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class VideoService {
    public static class ApiException extends RuntimeException {
        public final int status;
        public final String code;
        public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    }

    /** The only paths a player may ask for. Anything else is 404 before the store is touched. */
    static final Pattern PLAYABLE = Pattern.compile("master\\.m3u8|poster\\.jpg|(?:240p|360p|480p|720p|1080p)/(?:index\\.m3u8|seg_\\d{5}\\.ts)");

    private final VideoStore store;
    private final BlobStore blobs;
    private final VideoProperties props;
    private final Clock clock;

    VideoService(VideoStore store, BlobStore blobs, VideoProperties props, Clock clock) {
        this.store = store;
        this.blobs = blobs;
        this.props = props;
        this.clock = clock;
    }

    public VideoStore.Video create(String owner, String title) {
        if (title == null || title.isBlank() || title.length() > 200) throw new ApiException(400, "INVALID_TITLE", "title must be 1-200 characters");
        String id = UUID.randomUUID().toString();
        store.create(id, owner, title.strip(), clock.instant());
        return store.find(id).orElseThrow();
    }

    public VideoStore.Video upload(String owner, String id, InputStream in, String contentType, long declaredLength) {
        VideoStore.Video v = owned(owner, id);
        if (!v.status().equals("UPLOADING")) throw new ApiException(409, "ALREADY_UPLOADED", "this video already has its source");
        long max = props.maxSourceMb() * 1024 * 1024;
        if (declaredLength > max) throw new ApiException(413, "TOO_LARGE", "the source may be at most " + props.maxSourceMb() + " MB");
        if (contentType == null || !(contentType.startsWith("video/") || contentType.equals("application/octet-stream"))) throw new ApiException(415, "UNSUPPORTED_MEDIA_TYPE", "send the file as video/* or application/octet-stream");
        long n;
        try {
            n = blobs.put("src/" + id, in, max, contentType);
        } catch (BlobStore.TooLargeException e) {
            throw new ApiException(413, "TOO_LARGE", "the source may be at most " + props.maxSourceMb() + " MB");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (n == 0) { deleteSource(id); throw new ApiException(400, "EMPTY_UPLOAD", "the upload was empty"); }
        if (!store.uploaded(id, n, clock.instant())) throw new ApiException(409, "ALREADY_UPLOADED", "this video already has its source");
        return store.find(id).orElseThrow();
    }

    private void deleteSource(String id) {
        try { blobs.deletePrefix("src/" + id); } catch (IOException ignored) { /* nothing was stored */ }
    }

    public VideoStore.Video view(String id) { return find(id); }

    public List<VideoStore.Video> mine(String owner) { return store.byOwner(owner, 50); }

    public void delete(String owner, String id) {
        owned(owner, id);
        if (!store.delete(id, owner)) throw new ApiException(404, "VIDEO_NOT_FOUND", "no such video");
        try {
            blobs.deletePrefix("src/" + id);
            blobs.deletePrefix("hls/" + id);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A file for playback: only for READY videos and only whitelisted names. */
    public Optional<BlobStore.Blob> playable(String id, String path) {
        if (!PLAYABLE.matcher(path).matches()) return Optional.empty();
        VideoStore.Video v = find(id);
        if (!v.status().equals("READY")) return Optional.empty();
        try {
            return blobs.get("hls/" + id + "/" + path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private VideoStore.Video find(String id) {
        try { UUID.fromString(id); } catch (IllegalArgumentException e) { throw new ApiException(404, "VIDEO_NOT_FOUND", "no such video"); }
        return store.find(id).orElseThrow(() -> new ApiException(404, "VIDEO_NOT_FOUND", "no such video"));
    }

    private VideoStore.Video owned(String owner, String id) {
        VideoStore.Video v = find(id);
        if (!v.ownerId().equals(owner)) throw new ApiException(403, "NOT_YOUR_VIDEO", "this video belongs to someone else");
        return v;
    }
}
