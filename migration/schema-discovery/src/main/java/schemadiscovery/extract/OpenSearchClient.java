package schemadiscovery.extract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Minimal OpenSearch REST client: only the calls this example needs, over the JDK HTTP client. */
public final class OpenSearchClient {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final String baseUrl;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

  public OpenSearchClient(String baseUrl) {
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
  }

  public void recreateIndex(String index, JsonNode definition) {
    send("DELETE", "/" + index + "?ignore_unavailable=true", null, "application/json");
    send("PUT", "/" + index, definition.toString(), "application/json");
  }

  /** @param ndjson bulk body; throws if any item failed */
  public void bulk(String ndjson) {
    JsonNode response = send("POST", "/_bulk?refresh=true", ndjson, "application/x-ndjson");
    if (response.path("errors").asBoolean()) {
      throw new IllegalStateException("OpenSearch bulk indexing reported errors: " + response);
    }
  }

  public JsonNode search(String index, JsonNode body) {
    return send("POST", "/" + index + "/_search", body.toString(), "application/json");
  }

  public long count(String index) {
    return send("GET", "/" + index + "/_count", null, "application/json").path("count").asLong();
  }

  private JsonNode send(String method, String path, String body, String contentType) {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl + path))
        .timeout(Duration.ofSeconds(60))
        .header("Content-Type", contentType)
        .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    try {
      HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      if (r.statusCode() >= 300) {
        throw new IllegalStateException("OpenSearch " + method + " " + path + " -> " + r.statusCode() + ": " + r.body());
      }
      return JSON.readTree(r.body());
    } catch (IOException e) {
      throw new IllegalStateException("OpenSearch " + method + " " + path + " failed: " + e.getMessage(), e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
