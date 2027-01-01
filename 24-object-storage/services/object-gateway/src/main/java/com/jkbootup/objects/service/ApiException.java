package com.jkbootup.objects.service;

/** An answer that is not a success, with the short code that S3 clients know. */
public final class ApiException extends RuntimeException {
    public final int status;
    public final String code;

    public ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ApiException noSuchKey() { return new ApiException(404, "NoSuchKey", "there is no such object"); }
    public static ApiException noSuchBucket() { return new ApiException(404, "NoSuchBucket", "there is no such bucket"); }
    public static ApiException noSuchUpload() { return new ApiException(404, "NoSuchUpload", "there is no such open upload"); }
}
