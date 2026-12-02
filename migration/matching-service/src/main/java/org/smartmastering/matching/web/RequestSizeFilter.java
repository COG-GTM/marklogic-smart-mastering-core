package org.smartmastering.matching.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Request bodies are buffered whole before they are parsed, so their size is bounded up front. A body without a
 * Content-Length (chunked) is refused because its size is not known until it has been read.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestSizeFilter extends OncePerRequestFilter {
  private final long maxBytes;

  public RequestSizeFilter(@Value("${matching.max-request-bytes:10485760}") long maxBytes) {
    this.maxBytes = maxBytes;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (request.getHeader("Transfer-Encoding") != null && request.getContentLengthLong() < 0) {
      reject(response, 411, "Length Required", "A Content-Length header is required.");
    } else if (request.getContentLengthLong() > maxBytes) {
      reject(response, 413, "Payload Too Large", "The request body is larger than " + maxBytes + " bytes.");
    } else {
      chain.doFilter(request, response);
    }
  }

  private static void reject(HttpServletResponse response, int statusCode, String status, String message)
      throws IOException {
    response.setStatus(statusCode);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.getWriter().write("{\"errorResponse\":{\"statusCode\":" + statusCode + ",\"status\":\"" + status
        + "\",\"messageCode\":\"RESTAPI-SRVEXERR\",\"message\":\"" + message + "\"}}");
  }
}
