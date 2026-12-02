package io.smartmastering.merging.survivorship;

import io.smartmastering.merging.model.MergeOptions;
import io.smartmastering.merging.model.Source;
import io.smartmastering.merging.model.StoredDocument;
import io.smartmastering.merging.model.Triple;
import java.util.List;
import org.w3c.dom.Element;

/** The Java counterpart of the function named by merging:triple-merge. */
@FunctionalInterface
public interface TripleMergeAlgorithm {
  List<Triple> merge(MergeOptions options, List<StoredDocument> docs, List<Source> sources, Element tripleMergeSpec);
}
