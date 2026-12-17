package dev.doc2tex.team;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.multipart.MultipartException;

@RestControllerAdvice
class TeamErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> expected(ResponseStatusException failure) {
        String message = failure.getReason() == null ? "Request failed." : failure.getReason();
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of("message", message));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<?> tooLarge() {
        return ResponseEntity.status(413).body(Map.of("message", "Choose a file up to 10 MB."));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, MultipartException.class, HttpMessageNotReadableException.class})
    ResponseEntity<?> badInput() {
        return ResponseEntity.badRequest().body(Map.of("message", "Check the supplied fields and file."));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> failure(Exception exception) {
        if (exception instanceof ErrorResponse error) {
            return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", "Check the request and try again."));
        }
        org.slf4j.LoggerFactory.getLogger(TeamErrors.class).error("Request failed with {}", exception.getClass().getName());
        return ResponseEntity.internalServerError().body(Map.of("message", "The service could not complete this request."));
    }
}
