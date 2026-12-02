package io.smartmastering.merging.web;

import io.smartmastering.merging.merge.MergingService;
import io.smartmastering.merging.model.StoredDocument;
import io.smartmastering.merging.store.AuditStore;
import io.smartmastering.merging.store.DocumentStore;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.w3c.dom.Element;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Minimal stand-ins for two things the XQuery services got from MarkLogic itself: the built-in document
 * endpoint used to load source documents, and saving named merge options.
 */
@RestController
public class DataController {
  private final MergingService merging;
  private final DocumentStore documents;
  private final AuditStore audits;

  public DataController(MergingService merging, DocumentStore documents, AuditStore audits) {
    this.merging = merging;
    this.documents = documents;
    this.audits = audits;
  }

  @PutMapping(value = "/v1/documents", consumes = {MediaType.APPLICATION_XML_VALUE, MediaType.TEXT_XML_VALUE})
  public ResponseEntity<Void> putDocument(@RequestParam("uri") String uri,
      @RequestParam(value = "collection", required = false) List<String> collections, @RequestBody String body) {
    if (audits.get(uri) != null) {
      // one URI space as in MarkLogic: a document must not shadow the audit record the history points to
      throw new RestApiException(400, "URI is used by an audit record: " + uri);
    }
    merging.insertDocument(uri, Xml.parse(body), collections == null ? List.of(Ns.CONTENT_COLL) : collections);
    return ResponseEntity.status(HttpStatus.CREATED).build();
  }

  @GetMapping("/v1/documents")
  public ResponseEntity<String> getDocument(@RequestParam("uri") String uri) {
    StoredDocument doc = documents.get(uri);
    if (doc == null) {
      // audit records are documents in MarkLogic; the auditUri of the history responses resolves here
      Element prov = audits.get(uri);
      if (prov != null) {
        return xml(prov);
      }
      throw new RestApiException(404, "Document not found: " + uri);
    }
    return xml(doc.content());
  }

  private static ResponseEntity<String> xml(org.w3c.dom.Node content) {
    return ResponseEntity.ok().contentType(MediaType.APPLICATION_XML).body(Xml.serialize(content));
  }

  @PutMapping(value = "/v1/merge-options", consumes = {MediaType.APPLICATION_XML_VALUE, MediaType.TEXT_XML_VALUE})
  public ResponseEntity<Void> putOptions(@RequestParam("name") String name, @RequestBody String body) {
    merging.saveOptions(name, Xml.parse(body).getDocumentElement());
    return ResponseEntity.status(HttpStatus.CREATED).build();
  }
}
