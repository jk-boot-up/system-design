package com.jkbootup.video;

import com.jkbootup.video.core.TokenService;
import com.jkbootup.video.storage.BlobStore;
import com.jkbootup.video.storage.FsBlobStore;
import com.jkbootup.video.storage.S3BlobStore;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean TokenService tokenService(VideoProperties p, Clock clock) { return new TokenService(p.tokenSecret(), p.tokenTtl(), clock); }

    @Bean BlobStore blobStore(VideoProperties p) throws IOException {
        if (p.storage().equals("fs")) return new FsBlobStore(Path.of(p.fsRoot()));
        if (!p.storage().equals("s3")) throw new IllegalArgumentException("video.storage must be fs or s3");
        var b = S3Client.builder().region(Region.of(p.s3Region())).serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(p.s3AccessKey(), p.s3SecretKey())));
        if (p.s3Endpoint() != null && !p.s3Endpoint().isBlank()) b.endpointOverride(URI.create(p.s3Endpoint()));
        return new S3BlobStore(b.build(), p.s3Bucket());
    }
}
