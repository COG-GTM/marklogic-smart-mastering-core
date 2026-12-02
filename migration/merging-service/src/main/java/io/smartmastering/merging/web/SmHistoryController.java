package io.smartmastering.merging.web;

import io.smartmastering.merging.auditing.HistoryService;
import java.util.Map;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Port of services/sm-history-document.xqy and services/sm-history-properties.xqy. */
@RestController
public class SmHistoryController {
  private final HistoryService history;

  public SmHistoryController(HistoryService history) {
    this.history = history;
  }

  @GetMapping("/v1/resources/sm-history-document")
  public Map<String, Object> documentHistory(@RequestParam MultiValueMap<String, String> params) {
    String uri = Params.first(params, "uri");
    if (uri == null) {
      throw new RestApiException(400, "uri parameter is required");
    }
    return history.documentHistory(uri);
  }

  @GetMapping("/v1/resources/sm-history-properties")
  public Map<String, Object> propertyHistory(@RequestParam MultiValueMap<String, String> params) {
    String uri = Params.first(params, "uri");
    if (uri == null) {
      throw new RestApiException(400, "uri parameter is required");
    }
    return history.propertyHistory(uri, Params.all(params, "property"), null);
  }
}
