package com.jkbootup.sync;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param storage          "fs" (a directory) or "s3"
 * @param maxChunkBytes    largest accepted chunk
 * @param maxFileBytes     largest accepted file
 * @param keepVersions     versions kept per file; older ones are pruned and their unshared chunks collected
 * @param gcGrace          an unreferenced chunk is deleted only after this long unused, so chunks being uploaded are not collected
 */
@ConfigurationProperties("sync")
public record SyncProperties(String tokenSecret, boolean devTokens, Duration tokenTtl, String storage, String fsRoot, String s3Endpoint, String s3Bucket, String s3Region,
                             String s3AccessKey, String s3SecretKey, java.util.List<String> adminUsers, int maxChunkBytes, long maxFileBytes, int maxChunksPerFile, int keepVersions, boolean gcEnabled, Duration gcInterval, Duration gcGrace) {
    public SyncProperties {
        if (tokenSecret == null || tokenSecret.length() < 32) throw new IllegalArgumentException("sync.token-secret must be at least 32 characters");
    }
}
