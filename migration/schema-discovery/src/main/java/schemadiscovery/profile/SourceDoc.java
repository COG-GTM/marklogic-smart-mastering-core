package schemadiscovery.profile;

import schemadiscovery.model.SourceFormat;

/** One raw document. {@code uri} is its path relative to the corpus base, with forward slashes. */
public record SourceDoc(String uri, String collection, SourceFormat format, byte[] bytes) {}
