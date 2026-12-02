package schemadiscovery.model;

public enum SourceFormat {
  XML, JSON;

  public static SourceFormat ofFileName(String fileName) {
    return fileName.toLowerCase().endsWith(".json") ? JSON : XML;
  }
}
