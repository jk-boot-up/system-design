package com.jkbootup.video.core;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reads ffprobe's JSON. Rejects files with no video stream; takes rotation into account (a phone video stored 1920x1080 with a 90 degree tag is portrait). */
public final class ProbeParser {
    public static class UnsupportedMediaException extends RuntimeException {
        public UnsupportedMediaException(String message) { super(message); }
    }

    private ProbeParser() {}

    public static Ffmpeg.Probe parse(ObjectMapper json, String ffprobeJson) {
        JsonNode root = json.readTree(ffprobeJson);
        JsonNode video = null;
        boolean audio = false;
        for (JsonNode s : root.path("streams")) {
            String type = s.path("codec_type").asString("");
            if (type.equals("video") && video == null && s.path("disposition").path("attached_pic").asInt(0) == 0) video = s;
            if (type.equals("audio")) audio = true;
        }
        if (video == null) throw new UnsupportedMediaException("the file has no video stream");
        int w = video.path("width").asInt(0), h = video.path("height").asInt(0);
        if (w <= 0 || h <= 0) throw new UnsupportedMediaException("the video stream has no dimensions");
        int rotation = Math.abs(rotation(video)) % 180;
        if (rotation == 90) { int t = w; w = h; h = t; }
        double duration = root.path("format").path("duration").asString("").isEmpty() ? video.path("duration").asString("0").isEmpty() ? 0 : Double.parseDouble(video.path("duration").asString("0"))
                : Double.parseDouble(root.path("format").path("duration").asString("0"));
        if (duration <= 0) throw new UnsupportedMediaException("the file has no duration");
        return new Ffmpeg.Probe(w, h, duration, audio, fps(video));
    }

    public static int fps(JsonNode video) {
        String r = video.path("avg_frame_rate").asString("0/1");
        String[] p = r.split("/");
        try {
            double v = p.length == 2 ? Double.parseDouble(p[0]) / Double.parseDouble(p[1]) : Double.parseDouble(r);
            return v >= 1 && v <= 120 ? (int) Math.round(v) : 30;
        } catch (NumberFormatException e) {
            return 30;
        }
    }

    private static int rotation(JsonNode video) {
        JsonNode tag = video.path("tags").path("rotate");
        if (!tag.isMissingNode()) return Integer.parseInt(tag.asString("0"));
        for (JsonNode sd : video.path("side_data_list")) if (sd.has("rotation")) return sd.path("rotation").asInt(0);
        return 0;
    }
}
