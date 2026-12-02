package io.smartmastering.merging.web;

/** fn:error((), "RESTAPI-SRVEXERR", (400, "Bad Request", $message)). */
public class RestApiException extends RuntimeException {
  private final int status;

  public RestApiException(int status, String message) {
    super(message);
    this.status = status;
  }

  public int status() {
    return status;
  }
}
