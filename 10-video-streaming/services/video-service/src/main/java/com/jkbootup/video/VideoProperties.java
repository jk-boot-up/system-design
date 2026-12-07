package com.jkbootup.video;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param storage      "fs" (a directory) or "s3"
 * @param maxSourceMb  largest accepted upload
 * @param leaseTtl     a worker that does not finish within this loses the job to another worker
 * @param maxAttempts  after this many tries a video is marked FAILED
 */
@ConfigurationProperties("video")
public record VideoProperties(String tokenSecret, boolean devTokens, Duration tokenTtl, String storage, String fsRoot, String s3Endpoint, String s3Bucket, String s3Region,
                              String s3AccessKey, String s3SecretKey, long maxSourceMb, Duration leaseTtl, int maxAttempts, boolean workerEnabled, Duration processTimeout, int maxDurationMinutes) {
    public VideoProperties {
        if (tokenSecret == null || tokenSecret.length() < 32) throw new IllegalArgumentException("video.token-secret must be at least 32 characters");
    }
}
