package io.smartmastering.merging;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.smartmastering.merging.auditing.AuditTrace;
import io.smartmastering.merging.xml.Ns;
import java.util.Map;
import javax.xml.namespace.QName;
import org.junit.jupiter.api.Test;

/** Not part of the original suites: merge-impl:construct-type resolves the prefixes its module declares. */
class ConstructTypeTest {
  @Test
  void pathStepsUseModulePrefixesAndTheOptionsMap() {
    assertEquals(
        "{" + Ns.ES + "}envelope/{" + Ns.ES + "}instance/{urn:x}name",
        AuditTrace.constructType(new QName("", "name"), "/es:envelope/es:instance/x:name", Map.of("x", "urn:x")));
  }
}
