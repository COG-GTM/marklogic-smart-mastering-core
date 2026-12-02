package schemadiscovery.api;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import schemadiscovery.extract.OpenSearchClient;

@SpringBootApplication
public class ApiApplication {

  public static void run(String[] args) {
    SpringApplication.run(ApiApplication.class, args);
  }

  @Bean
  OpenSearchClient openSearchClient(@Value("${sd.opensearch-url}") String url) {
    return new OpenSearchClient(url);
  }

  @Bean
  OpenAPI openApi() {
    return new OpenAPI().info(new Info()
        .title("Schema discovery consumer API")
        .version("0.1.0")
        .description("Read access to documents extracted from a schemaless document store. Each entity "
            + "publishes its JSON Schema at /api/entities/{entity}/schema and its data dictionary at "
            + "/api/entities/{entity}/dictionary; read those to learn the fields, their source paths, "
            + "presence rates and known ambiguities. Typed fields are PostgreSQL columns, variable parts "
            + "are under 'variable', free text is under 'fulltext' and searchable with 'q'."));
  }
}
