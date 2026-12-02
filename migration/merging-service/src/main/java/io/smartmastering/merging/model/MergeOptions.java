package io.smartmastering.merging.model;

import org.w3c.dom.Element;

/** A merging:options element and, when it was read from the store, its URI (xdmp:node-uri). */
public record MergeOptions(Element root, String uri) {}
