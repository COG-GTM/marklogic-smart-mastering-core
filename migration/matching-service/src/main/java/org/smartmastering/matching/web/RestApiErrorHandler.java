package org.smartmastering.matching.web;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Renders errors in the shape of the MarkLogic REST API error response. */
@RestControllerAdvice
public class RestApiErrorHandler {

  @ExceptionHandler(RestApiException.class)
  public ResponseEntity<Map<String, Object>> restApi(RestApiException e) {
    return error(e.statusCode(), e.status(), e.getMessage());
  }

  /** Options or documents the migrated matcher cannot work with. */
  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String, Object>> badInput(IllegalArgumentException e) {
    return error(400, "Bad Request", e.getMessage());
  }

  private static ResponseEntity<Map<String, Object>> error(int statusCode, String status, String message) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("statusCode", statusCode);
    body.put("status", status);
    body.put("messageCode", "RESTAPI-SRVEXERR");
    body.put("message", message);
    return ResponseEntity.status(statusCode).contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("errorResponse", body));
  }
}
