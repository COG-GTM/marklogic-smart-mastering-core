package io.smartmastering.merging.merge;

import java.util.HashSet;
import java.util.Set;

/**
 * State MarkLogic keeps per request or transaction: fn:current-dateTime(), xdmp:get-current-user(),
 * xdmp:request(), the write locks taken so far, and telemetry's "already incremented" flag.
 */
public final class RequestContext {
  private final String now;
  private final String user;
  private final String requestId;
  private final Set<String> writeLocks = new HashSet<>();
  private final Set<String> archived = new HashSet<>();
  private boolean telemetryIncremented;

  public RequestContext(String now, String user, String requestId) {
    this.now = now;
    this.user = user;
    this.requestId = requestId;
  }

  public String now() {
    return now;
  }

  public String user() {
    return user;
  }

  public String requestId() {
    return requestId;
  }

  public Set<String> writeLocks() {
    return writeLocks;
  }

  public Set<String> archived() {
    return archived;
  }

  public boolean telemetryIncremented() {
    return telemetryIncremented;
  }

  public void markTelemetryIncremented() {
    telemetryIncremented = true;
  }
}
