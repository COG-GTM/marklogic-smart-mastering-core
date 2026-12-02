package io.smartmastering.merging.merge;

import io.smartmastering.merging.auditing.AuditTrace;
import io.smartmastering.merging.auditing.ProvOService;
import io.smartmastering.merging.merge.MergeEngine.MergeModel;
import io.smartmastering.merging.model.MergeOptions;
import io.smartmastering.merging.model.StoredDocument;
import io.smartmastering.merging.model.Triple;
import io.smartmastering.merging.store.AuditStore;
import io.smartmastering.merging.store.AuditStore.AuditRecord;
import io.smartmastering.merging.store.DocumentStore;
import io.smartmastering.merging.store.OptionsStore;
import io.smartmastering.merging.store.TripleStore;
import io.smartmastering.merging.store.UsageMetrics;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.xml.datatype.XMLGregorianCalendar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Port of merging.xqy and the updating half of survivorship/merging/base.xqy: merge documents, preview
 * a merge, and roll a merge back. Each public method runs in one database transaction, as each MarkLogic
 * request did.
 */
@Service
public class MergingService {
  private static final Logger log = LoggerFactory.getLogger(MergingService.class);

  private final MergeEngine engine;
  private final DocumentStore documents;
  private final OptionsStore optionsStore;
  private final AuditStore audits;
  private final TripleStore triples;
  private final UsageMetrics metrics;
  private final ProvOService provO;
  private final RequestContexts contexts;
  private final boolean provOEnabled;

  public MergingService(MergeEngine engine, DocumentStore documents, OptionsStore optionsStore, AuditStore audits,
      TripleStore triples, UsageMetrics metrics, ProvOService provO, RequestContexts contexts,
      @Value("${merging.auditing.prov-o-enabled:false}") boolean provOEnabled) {
    this.engine = engine;
    this.documents = documents;
    this.optionsStore = optionsStore;
    this.audits = audits;
    this.triples = triples;
    this.metrics = metrics;
    this.provO = provO;
    this.contexts = contexts;
    this.provOEnabled = provOEnabled;
  }

  // ---- options ----

  /** merging:save-options. */
  @Transactional
  public void saveOptions(String name, Element options) {
    optionsStore.save(name, options);
  }

  /** merging:get-options($name, "xml"). */
  @Transactional(readOnly = true)
  public MergeOptions getOptions(String name) {
    MergeOptions options = optionsStore.get(name);
    if (options == null) {
      throw new MissingConfigException("no options doc found at URI '" + OptionsStore.uriFor(name) + "'");
    }
    if (!Ns.MERGING.equals(options.root().getNamespaceURI()) || !"options".equals(options.root().getLocalName())) {
      throw new MissingConfigException("no merging:options node found at root of doc(" + OptionsStore.uriFor(name) + ")");
    }
    return options;
  }

  /** merging:get-options("xml"). */
  @Transactional(readOnly = true)
  public List<MergeOptions> getAllOptions() {
    return optionsStore.getAll();
  }

  /** merging:get-option-names. */
  @Transactional(readOnly = true)
  public List<String> getOptionNames() {
    return optionsStore.names();
  }

  // ---- documents ----

  /** xdmp:document-insert, for loading source documents. */
  @Transactional
  public void insertDocument(String uri, Node content, Collection<String> collections) {
    documents.insert(uri, content, collections);
  }

  // ---- merging ----

  /** merging:build-merge-models-by-uri: build the merged document without saving anything (preview). */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Element buildMergeModelsByUri(List<String> uris, MergeOptions options) {
    return engine.buildMergeModelsByUri(contexts.current(), uris, options, engine.previewId(uris)).value();
  }

  /** merging:save-merge-models-by-uri with a generated id. */
  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public Element saveMergeModelsByUri(List<String> uris, MergeOptions options) {
    return saveMergeModelsByUri(uris, options, UUID.randomUUID().toString());
  }

  /**
   * merge-impl:save-merge-models-by-uri: build the merged document, store its audit record, archive the
   * source documents and insert the merged document.
   *
   * @return the merged envelope, or null when every URI was already written in this transaction
   */
  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public Element saveMergeModelsByUri(List<String> uris, MergeOptions options, String id) {
    RequestContext ctx = contexts.current();
    if (!ctx.telemetryIncremented()) {
      metrics.increment();
      ctx.markTelemetryIncremented();
    }
    // merge-impl:all-merged
    if (ctx.writeLocks().containsAll(uris)) {
      log.debug("Skipping merge because all uris to be merged ({}) were already write-locked", String.join(", ", uris));
      return null;
    }
    // MarkLogic reads the sources under read locks. Here the transaction reads one snapshot
    // (REPEATABLE READ) and locks the sources; a concurrent source update fails the merge instead of mixing revisions.
    for (String uri : new java.util.TreeSet<>(uris)) {
      documents.lockForUpdate(uri);
    }
    MergeModel model = engine.buildMergeModelsByUri(ctx, uris, options, id);
    String mergeUri = model.uri();
    storeAudit(model.auditTrace());

    Element onMerge = CollectionsHandler.eventOptions(options.root(), Ns.ON_MERGE_EVENT);
    List<String> distinctUris = new ArrayList<>();
    for (String uri : new LinkedHashSet<>(uris)) {
      if (documents.exists(uri) && !uri.equals(mergeUri)) {
        distinctUris.add(uri);
      }
    }
    // Collections are read before the sources are archived: updates are not visible within the
    // transaction that makes them in MarkLogic.
    Map<String, List<String>> collectionsByUri = new LinkedHashMap<>();
    for (String uri : distinctUris) {
      List<String> colls = new ArrayList<>(documents.collections(uri));
      colls.remove(Ns.ARCHIVED_COLL);
      collectionsByUri.put(uri, colls);
    }
    for (String uri : distinctUris) {
      archiveDocument(ctx, uri, options.root());
    }
    documents.insert(mergeUri, model.value(), CollectionsHandler.onMerge(collectionsByUri, onMerge));
    ctx.writeLocks().add(mergeUri);
    return model.value();
  }

  private void storeAudit(AuditTrace.Built audit) {
    audits.insert(audit.uri(), audit.provDocument());
    if (provOEnabled) {
      List<Triple> provTriples = provO.buildSemanticInfo(audit.provDocument());
      triples.insert(ProvOService.AUDITING_GRAPH, null, provTriples);
    }
  }

  /** merge-impl:archive-document. */
  private void archiveDocument(RequestContext ctx, String uri, Element options) {
    documents.lockForUpdate(uri);
    ctx.writeLocks().add(uri);
    if (!ctx.archived().add(uri)) {
      return;
    }
    Map<String, List<String>> byUri = Map.of(uri, documents.collections(uri));
    documents.setCollections(uri,
        CollectionsHandler.onArchive(byUri, CollectionsHandler.eventOptions(options, Ns.ON_ARCHIVE_EVENT)));
  }

  /** merging:rollback-merge($uri): keep the audit trail and block future matches. */
  @Transactional
  public void rollbackMerge(String mergedDocUri) {
    rollbackMerge(mergedDocUri, true, true);
  }

  /** merging:rollback-merge($uri, $retain-rollback-info). */
  @Transactional
  public void rollbackMerge(String mergedDocUri, boolean retainRollbackInfo) {
    rollbackMerge(mergedDocUri, retainRollbackInfo, true);
  }

  /**
   * merge-impl:rollback-merge: undo the most recent merge recorded for a merged document. The source
   * documents of that merge return to their collections; the merged document is archived (or deleted
   * when rollback information is not retained); the pairs are optionally blocked from matching again.
   */
  @Transactional
  public void rollbackMerge(String mergedDocUri, boolean retainRollbackInfo, boolean blockFutureMerges) {
    RequestContext ctx = contexts.current();

    AuditRecord latestReceipt = null;
    XMLGregorianCalendar latestTime = null;
    for (AuditRecord receipt : audits.receiptsForDocUri(mergedDocUri)) {
      XMLGregorianCalendar time = null;
      for (Element t : Xml.descendants(receipt.provDocument(), Ns.PROV, "time")) {
        time = Xml.dateTime(Xml.string(t));
      }
      if (latestReceipt == null || (time != null && (latestTime == null || Xml.compareDateTime(time, latestTime) > 0))) {
        latestReceipt = receipt;
        latestTime = time;
      }
    }
    if (latestReceipt == null) {
      return;
    }

    StoredDocument mergedDoc = documents.get(mergedDocUri);
    List<Element> headers = mergedDoc == null ? List.of() : Xml.path(mergedDoc.content(), null, "envelope", "headers");
    String mergeOptionsRef = null;
    List<Element> contributing = new ArrayList<>();
    for (Element h : headers) {
      for (Element mo : Xml.children(h, null, "merge-options")) {
        for (Element v : Xml.children(mo, null, "value")) {
          // the merge's own sm:merge-options is written before any header carried over from a source
          mergeOptionsRef = mergeOptionsRef == null ? Xml.string(v) : mergeOptionsRef;
        }
      }
      for (Element merges : Xml.children(h, null, "merges")) {
        contributing.addAll(Xml.children(merges, null, "document-uri"));
      }
    }
    boolean castableAsHex = MergeEngine.isHexBinary(mergeOptionsRef);
    MergeOptions mergeOptions = null;
    if (castableAsHex) {
      Element root = MergeEngine.unzipOptions(mergeOptionsRef);
      mergeOptions = root == null ? null : new MergeOptions(root, null);
    } else if (mergeOptionsRef != null) {
      mergeOptions = optionsStore.getByUri(mergeOptionsRef);
    }
    Element optionsRoot = mergeOptions == null ? null : mergeOptions.root();

    List<XMLGregorianCalendar> lastMerges = new ArrayList<>();
    for (Element du : contributing) {
      if (du.hasAttribute("last-merge")) {
        lastMerges.add(Xml.dateTime(du.getAttribute("last-merge")));
      }
    }
    XMLGregorianCalendar lastMergeDateTime = Xml.maxDateTime(lastMerges);
    List<String> previousUris = new ArrayList<>();
    if (lastMergeDateTime == null) {
      for (Element previous : Xml.children(latestReceipt.provDocument(), Ns.AUDITING, "previous-uri")) {
        previousUris.add(Xml.string(previous));
      }
    } else {
      for (Element du : contributing) {
        XMLGregorianCalendar t = du.hasAttribute("last-merge") ? Xml.dateTime(du.getAttribute("last-merge")) : null;
        if (t != null && Xml.compareDateTime(t, lastMergeDateTime) == 0) {
          previousUris.add(Xml.string(du));
        }
      }
    }
    boolean mergeDocInPrevious = previousUris.contains(mergedDocUri);

    if (blockFutureMerges) {
      triples.blockMatches(previousUris);
    }
    Element onMerge = CollectionsHandler.eventOptions(optionsRoot, Ns.ON_MERGE_EVENT);
    for (String previousUri : previousUris) {
      if (previousUri.equals(mergedDocUri) || documents.sourceOfOtherMergedDoc(previousUri, mergedDocUri)) {
        continue;
      }
      if (!documents.exists(previousUri)) {
        continue;
      }
      List<String> colls = new ArrayList<>(documents.collections(previousUri));
      colls.remove(Ns.ARCHIVED_COLL);
      documents.setCollections(previousUri, CollectionsHandler.onMerge(Map.of(previousUri, colls), onMerge));
      ctx.writeLocks().add(previousUri);
    }

    if (mergeDocInPrevious) {
      if (mergeOptions != null) {
        List<String> remaining = new ArrayList<>();
        for (Element du : contributing) {
          if (!previousUris.contains(Xml.string(du))) {
            remaining.add(Xml.string(du));
          }
        }
        saveMergeModelsByUri(remaining, mergeOptions);
      }
    } else if (retainRollbackInfo) {
      archiveDocument(ctx, mergedDocUri, optionsRoot);
    } else {
      documents.delete(mergedDocUri);
    }

    if (retainRollbackInfo) {
      auditTraceRollback(ctx, latestReceipt.provDocument());
    } else {
      audits.delete(latestReceipt.uri());
    }
  }

  /** auditing:audit-trace-rollback: one rollback record per document restored from the merged one. */
  private void auditTraceRollback(RequestContext ctx, Element prov) {
    StringBuilder mergedUri = new StringBuilder();
    List<String> originals = new ArrayList<>();
    for (Element e : Xml.children(prov)) {
      boolean entityKind = Ns.PROV.equals(e.getNamespaceURI())
          && (e.getLocalName().equals("collection") || e.getLocalName().equals("entity"));
      if (!entityKind) {
        continue;
      }
      String type = Xml.string(Xml.child(e, Ns.PROV, "type"));
      if (type.startsWith("result of record ")) {
        mergedUri.append(Xml.string(Xml.child(e, Ns.PROV, "label")));
      } else if (type.startsWith("contributing record for ")) {
        originals.add(Xml.string(Xml.child(e, null, "label")));
      }
    }
    for (String original : originals) {
      if (!original.equals(mergedUri.toString())) {
        storeAudit(AuditTrace.build(ctx, Ns.ROLLBACK_ACTION, List.of(mergedUri.toString()), original, List.of()));
      }
    }
  }

  /** Raised where the XQuery raises SM-MISSING-CONFIG. */
  public static class MissingConfigException extends RuntimeException {
    public MissingConfigException(String message) {
      super(message);
    }
  }
}
