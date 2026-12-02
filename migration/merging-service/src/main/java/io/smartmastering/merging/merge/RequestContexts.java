package io.smartmastering.merging.merge;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Hands out one {@link RequestContext} per database transaction. */
@Component
public class RequestContexts {
  private static final Object KEY = new Object();
  private static final SecureRandom RANDOM = new SecureRandom();

  private final String defaultUser;

  public RequestContexts(@Value("${merging.default-user:admin}") String defaultUser) {
    this.defaultUser = defaultUser;
  }

  public RequestContext current() {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      return create();
    }
    RequestContext ctx = (RequestContext) TransactionSynchronizationManager.getResource(KEY);
    if (ctx == null) {
      ctx = create();
      TransactionSynchronizationManager.bindResource(KEY, ctx);
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCompletion(int status) {
          TransactionSynchronizationManager.unbindResourceIfPossible(KEY);
        }
      });
    }
    return ctx;
  }

  private RequestContext create() {
    String now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS)
        .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    return new RequestContext(now, currentUser(), Long.toUnsignedString(RANDOM.nextLong()));
  }

  private String currentUser() {
    RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
    if (attrs instanceof ServletRequestAttributes sra && sra.getRequest().getRemoteUser() != null) {
      return sra.getRequest().getRemoteUser();
    }
    return defaultUser;
  }
}
