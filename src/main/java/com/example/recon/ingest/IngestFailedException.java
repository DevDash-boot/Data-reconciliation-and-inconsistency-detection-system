package com.example.recon.ingest;

/** 수집 실패. 배치는 만들어지지 않는다. */
public class IngestFailedException extends RuntimeException {

    public IngestFailedException(String message) {
        super(message);
    }
}
