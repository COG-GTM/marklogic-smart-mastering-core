package io.smartmastering.merging.web;

import io.smartmastering.merging.merge.MergingService.MissingConfigException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Renders errors in the shape of the MarkLogic REST API errorResponse. */
@RestControllerAdvice
public class RestErrorHandler {

  @ExceptionHandler(RestApiException.class)
  public ResponseEntity<Map<String, Object>> rest(RestApiException e) {
    return error(HttpStatus.valueOf(e.status()), "RESTAPI-SRVEXERR", e.getMessage());
  }

  @ExceptionHandler(MissingConfigException.class)
  public ResponseEntity<Map<String, Object>> missingConfig(MissingConfigException e) {
    return error(HttpStatus.INTERNAL_SERVER_ERROR, "SM-MISSING-CONFIG", e.getMessage());
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException e) {
    return error(HttpStatus.BAD_REQUEST, "RESTAPI-SRVEXERR", e.getMessage());
  }

  private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String message) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("statusCode", status.value());
    body.put("status", status.getReasonPhrase());
    body.put("messageCode", code);
    body.put("message", message);
    return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("errorResponse", body));
  }
}
