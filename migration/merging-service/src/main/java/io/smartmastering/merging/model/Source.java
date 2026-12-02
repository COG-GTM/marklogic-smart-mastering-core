package io.smartmastering.merging.model;

/**
 * Where a value came from: the {"name", "dateTime", "documentUri"} object built by merge-impl:get-sources.
 * Instances compare by identity, as the XQuery nodes they replace do.
 */
public final class Source {
  private final String name;
  private final String dateTime;
  private final String documentUri;

  public Source(String name, String dateTime, String documentUri) {
    this.name = name == null ? "" : name;
    this.dateTime = dateTime == null ? "" : dateTime;
    this.documentUri = documentUri;
  }

  public String name() {
    return name;
  }

  public String dateTime() {
    return dateTime;
  }

  public String documentUri() {
    return documentUri;
  }

  @Override
  public String toString() {
    return "Source[" + name + ", " + dateTime + ", " + documentUri + "]";
  }
}
