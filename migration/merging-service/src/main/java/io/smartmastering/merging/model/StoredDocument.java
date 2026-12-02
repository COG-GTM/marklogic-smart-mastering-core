package io.smartmastering.merging.model;

import java.util.List;
import org.w3c.dom.Document;

/** A document with its URI and collections (fn:doc, xdmp:node-uri, xdmp:document-get-collections). */
public record StoredDocument(String uri, long seq, Document content, List<String> collections) {}
