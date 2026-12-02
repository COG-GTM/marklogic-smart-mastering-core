package org.smartmastering.matching.web;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.smartmastering.matching.Matcher;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.options.MatchOptionsService;
import org.smartmastering.matching.store.BlockStore;
import org.smartmastering.matching.store.DocumentStore;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Minimal endpoints for the data sm-match reads: documents, match options and match blocks. In MarkLogic these
 * were written through /v1/documents and the sm-match-options and sm-block-match extensions, which are not part
 * of this migration; these endpoints exist so the service can be loaded and used on its own.
 */
@RestController
public class SupportController {
  private final DocumentStore documents;
  private final MatchOptionsService optionsService;
  private final BlockStore blocks;

  public SupportController(DocumentStore documents, MatchOptionsService optionsService, BlockStore blocks) {
    this.documents = documents;
    this.optionsService = optionsService;
    this.blocks = blocks;
  }

  @PutMapping("/v1/documents")
  public ResponseEntity<Void> putDocument(@RequestParam String uri,
                                          @RequestParam(name = "collection", required = false) List<String> collections,
                                          @RequestBody String content) {
    documents.insert(uri, content, collections == null ? List.of(Matcher.CONTENT_COLL) : collections);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/v1/documents")
  public ResponseEntity<String> getDocument(@RequestParam String uri) {
    return documents.content(uri)
        .map(c -> untrusted()
            .contentType(c.stripLeading().startsWith("<") ? MediaType.APPLICATION_XML : MediaType.APPLICATION_JSON)
            .body(c))
        .orElse(ResponseEntity.notFound().build());
  }

  @DeleteMapping("/v1/documents")
  public ResponseEntity<Void> deleteDocument(@RequestParam String uri) {
    documents.delete(uri);
    return ResponseEntity.noContent().build();
  }

  @PutMapping("/v1/match-options/{name}")
  public ResponseEntity<Void> putOptions(@PathVariable String name, @RequestBody String options) {
    optionsService.saveOptions(name, options);
    return ResponseEntity.noContent().build();
  }

  @GetMapping(value = "/v1/match-options/{name}", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<JsonNode> getOptionsAsJson(@PathVariable String name) {
    return optionsService.getOptionsAsJson(name).<ResponseEntity<JsonNode>>map(ResponseEntity::ok)
        .orElse(ResponseEntity.notFound().build());
  }

  @GetMapping(value = "/v1/match-options/{name}", params = "format=xml", produces = MediaType.APPLICATION_XML_VALUE)
  public ResponseEntity<String> getOptionsAsXml(@PathVariable String name) {
    return optionsService.getOptionsAsXml(name).map(e -> untrusted().body(Xml.serialize(e)))
        .orElse(ResponseEntity.notFound().build());
  }

  @GetMapping("/v1/match-options")
  public List<String> optionNames() {
    return optionsService.getOptionNames();
  }

  @GetMapping("/v1/match-blocks")
  public List<String> getBlocks(@RequestParam String uri) {
    return blocks.getBlocks(uri);
  }

  @PutMapping("/v1/match-blocks")
  public ResponseEntity<Void> blockMatch(@RequestParam String uri1, @RequestParam String uri2) {
    blocks.blockMatch(uri1, uri2);
    return ResponseEntity.noContent().build();
  }

  @DeleteMapping("/v1/match-blocks")
  public boolean allowMatch(@RequestParam String uri1, @RequestParam String uri2) {
    return blocks.allowMatch(uri1, uri2);
  }

  /** Stored content is untrusted: never let a browser render or script it on this origin. */
  private static ResponseEntity.BodyBuilder untrusted() {
    return ResponseEntity.ok()
        .header("X-Content-Type-Options", "nosniff")
        .header("Content-Security-Policy", "sandbox; default-src 'none'")
        .header("Content-Disposition", "attachment");
  }
}
