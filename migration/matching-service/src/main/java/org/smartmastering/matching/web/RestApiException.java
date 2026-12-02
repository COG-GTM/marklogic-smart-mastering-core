package org.smartmastering.matching.web;

/** fn:error((), "RESTAPI-SRVEXERR", ($status-code, $status, $message)) */
public class RestApiException extends RuntimeException {
  private final int statusCode;
  private final String status;

  public RestApiException(int statusCode, String status, String message) {
    super(message);
    this.statusCode = statusCode;
    this.status = status;
  }

  public int statusCode() {
    return statusCode;
  }

  public String status() {
    return status;
  }
}
