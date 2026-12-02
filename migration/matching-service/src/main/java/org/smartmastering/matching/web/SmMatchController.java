package org.smartmastering.matching.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.smartmastering.matching.Matcher;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.content.Json;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.options.MatchOptions;
import org.smartmastering.matching.options.MatchOptionsService;
import org.smartmastering.matching.options.OptionsCodec;
import org.smartmastering.matching.query.Terms;
import org.smartmastering.matching.store.DocumentStore;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.w3c.dom.Element;

/**
 * Port of services/sm-match.xqy, kept at the path the MarkLogic REST API served it on. Parameters are accepted
 * with the rs: prefix that the REST API requires for resource extensions, and without it.
 */
@RestController
@RequestMapping("/v1/resources/sm-match")
public class SmMatchController {
  private static final ObjectMapper JSON = Json.MAPPER;

  private final Matcher matcher;
  private final MatchOptionsService optionsService;
  private final DocumentStore documents;

  public SmMatchController(Matcher matcher, MatchOptionsService optionsService, DocumentStore documents) {
    this.matcher = matcher;
    this.optionsService = optionsService;
    this.documents = documents;
  }

  /** GET and PUT delegate to post(), as in the XQuery. */
  @RequestMapping(method = {RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT},
      produces = MediaType.APPLICATION_JSON_VALUE)
  public JsonNode post(HttpServletRequest request, @RequestBody(required = false) String body) {
    // The XQuery get() passes an empty $input to post(), so a body sent with GET is ignored.
    if ("GET".equals(request.getMethod())) body = null;
    JsonNode jsonBody = null;
    Element xmlBody = null;
    if (body != null && !body.isBlank()) {
      try {
        if (body.stripLeading().startsWith("{") || body.stripLeading().startsWith("[")) {
          jsonBody = JSON.readTree(body);
        } else {
          xmlBody = ContentDocument.parseXml(body);
        }
      } catch (Exception e) {
        throw new RestApiException(400, "Bad Request", "The request body is neither well-formed JSON nor XML.");
      }
    }

    // $input/(*:document|object-node("document")), else fn:doc($uri)
    String uri = param(request, "uri");
    ContentDocument document = null;
    if (jsonBody != null && jsonBody.path("document").isObject()) {
      document = ContentDocument.fromJson(null, jsonBody.get("document"));
    } else if (xmlBody != null && "document".equals(xmlBody.getLocalName())) {
      document = ContentDocument.fromXml(null, xmlBody);
    } else if (uri != null) {
      document = documents.document(uri).orElse(null);
    }
    if (document == null) {
      throw new RestApiException(400, "Bad Request",
          "A valid uri parameter or document in the POST body is required.");
    }

    // matcher:get-options($params.options), else the options in the body
    MatchOptions options = null;
    String optionsName = param(request, "options");
    if (optionsName != null) {
      options = optionsService.getOptionsAsXml(optionsName).map(MatchOptions::ofXml).orElse(null);
    } else if (jsonBody != null && jsonBody.path("options").isObject()) {
      options = MatchOptions.ofJson(jsonBody);
    } else if (xmlBody != null) {
      for (Element child : Xml.children(xmlBody, "options")) {
        if (OptionsCodec.MATCHER_NS.equals(child.getNamespaceURI())) {
          options = MatchOptions.ofXml(child);
          break;
        }
      }
    }
    if (options == null) {
      throw new RestApiException(400, "Bad Request",
          "A valid option parameter or option config in the POST body is required.");
    }

    Integer startParam = integerParam(request, "start");
    int start = startParam != null ? startParam : 1;
    Integer pageLengthParam = integerParam(request, "pageLength");
    int pageLength = pageLengthParam != null ? pageLengthParam : options.maxScan().orElse(20);

    String include = param(request, "includeMatches");
    Boolean includeMatches = include == null ? Boolean.FALSE : Terms.bool(include);
    if (includeMatches == null) {
      throw new RestApiException(400, "Bad Request",
          "Your request included an invalid value for the includeMatches parameter.  A boolean value (true or false) is required.");
    }

    return matcher.findDocumentMatchesByOptions(document, options, start, pageLength, includeMatches).toJson();
  }

  @DeleteMapping
  public void delete() {
    throw new RestApiException(405, "Method Not Allowed", "DELETE is not implemented");
  }

  private static String param(HttpServletRequest request, String name) {
    String value = request.getParameter("rs:" + name);
    return value != null ? value : request.getParameter(name);
  }

  private static Integer integerParam(HttpServletRequest request, String name) {
    String value = param(request, name);
    if (value == null) return null;
    try {
      return Integer.valueOf(value.strip());
    } catch (NumberFormatException e) {
      throw new RestApiException(400, "Bad Request", "The " + name + " parameter must be an integer.");
    }
  }
}
