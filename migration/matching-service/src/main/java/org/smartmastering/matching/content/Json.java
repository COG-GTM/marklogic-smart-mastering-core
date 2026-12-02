package org.smartmastering.matching.content;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;

/** The JSON reader for request and document content. */
public final class Json {
  /**
   * Rejects content with anything after the first value, and keeps decimals exact so that equal numbers compare
   * equal however they are written.
   */
  public static final ObjectMapper MAPPER = new ObjectMapper()
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
      .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
      .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);

  private Json() {}

  /** Text of a JSON number without scientific notation, unless the exponent is extreme. */
  public static String numberText(JsonNode n) {
    if (!n.isBigDecimal()) return n.asText();
    BigDecimal d = n.decimalValue();
    return Math.abs(d.scale()) <= 400 ? d.toPlainString() : d.toString();
  }
}
