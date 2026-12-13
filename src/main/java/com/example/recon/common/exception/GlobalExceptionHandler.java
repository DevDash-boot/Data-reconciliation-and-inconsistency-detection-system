package com.example.recon.common.exception;

import com.example.recon.ai.AiCallException;
import com.example.recon.ai.AiUnavailableException;
import com.example.recon.upload.InvalidCsvException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler({BadRequestException.class, InvalidCsvException.class})
    public ResponseEntity<ErrorResponse> badRequest(RuntimeException e) {
        return build(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage());
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ErrorResponse> notFound(NotFoundException e) {
        return build(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ErrorResponse> conflict(ConflictException e) {
        return build(HttpStatus.CONFLICT, "CONFLICT", e.getMessage());
    }

    @ExceptionHandler(JobFailedException.class)
    public ResponseEntity<ErrorResponse> jobFailed(JobFailedException e) {
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "JOB_FAILED", e.getMessage());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> tooLarge(MaxUploadSizeExceededException e) {
        return build(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "업로드 파일이 너무 큽니다");
    }

    @ExceptionHandler(AiUnavailableException.class)
    public ResponseEntity<ErrorResponse> aiDisabled(AiUnavailableException e) {
        return build(HttpStatus.SERVICE_UNAVAILABLE, "AI_DISABLED", e.getMessage());
    }

    @ExceptionHandler(AiCallException.class)
    public ResponseEntity<ErrorResponse> aiError(AiCallException e) {
        return build(HttpStatus.BAD_GATEWAY, "AI_ERROR", e.getMessage());
    }

    @ExceptionHandler(com.example.recon.ingest.IngestFailedException.class)
    public ResponseEntity<ErrorResponse> ingestFailed(com.example.recon.ingest.IngestFailedException e) {
        return build(HttpStatus.BAD_GATEWAY, "INGEST_FAILED", e.getMessage());
    }

    private ResponseEntity<ErrorResponse> build(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ErrorResponse(code, message));
    }
}
