package io.smartmastering.merging.web;

import io.smartmastering.merging.merge.MergingService;
import io.smartmastering.merging.model.MergeOptions;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.w3c.dom.Element;

/** Port of services/sm-merge.xqy, served at the same path with the same parameters. */
@RestController
@RequestMapping("/v1/resources/sm-merge")
public class SmMergeController {
  private final MergingService merging;

  public SmMergeController(MergingService merging) {
    this.merging = merging;
  }

  /**
   * Merge the documents named by rs:uri using the options named by rs:options or sent in the body.
   * With rs:preview=true the merged document is returned but nothing is saved.
   */
  @RequestMapping(method = {RequestMethod.POST, RequestMethod.PUT})
  public ResponseEntity<String> merge(@RequestParam MultiValueMap<String, String> params,
      @RequestBody(required = false) String body) {
    List<String> uris = Params.all(params, "uri");
    if (uris.isEmpty()) {
      throw new RestApiException(400, "uri parameter is required");
    }
    MergeOptions options = null;
    if (body != null && !body.isBlank()) {
      String trimmed = body.trim();
      if (trimmed.startsWith("{")) {
        throw new RestApiException(400, "JSON merge options in the request body are not supported; send XML options.");
      }
      Element root = Xml.parse(trimmed).getDocumentElement();
      if (root.getLocalName().equals("options")) {
        options = new MergeOptions(root, null);
      }
    }
    if (options == null) {
      String name = Params.first(params, "options");
      if (name == null) {
        throw new RestApiException(400, "A valid option parameter or option config in the POST body is required.");
      }
      options = merging.getOptions(name);
    }
    Element merged = "true".equals(Params.first(params, "preview"))
        ? merging.buildMergeModelsByUri(uris, options)
        : merging.saveMergeModelsByUri(uris, options);
    return ResponseEntity.ok().contentType(MediaType.APPLICATION_XML).body(merged == null ? "" : Xml.serialize(merged));
  }

  /** Roll back the merge that produced rs:mergedUri. rs:retainAuditTrail=false also deletes its records. */
  @DeleteMapping
  public Map<String, Object> rollback(@RequestParam MultiValueMap<String, String> params) {
    String mergedUri = Params.first(params, "mergedUri");
    if (mergedUri == null) {
      throw new RestApiException(400, "mergedUri parameter is required");
    }
    merging.rollbackMerge(mergedUri, !"false".equals(Params.first(params, "retainAuditTrail")));
    return Map.of("success", true);
  }
}
