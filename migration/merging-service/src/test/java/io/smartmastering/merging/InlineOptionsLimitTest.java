package io.smartmastering.merging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.smartmastering.merging.merge.MergeEngine;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

/** Not part of the original suites: the size limit of options embedded in a merged document. */
class InlineOptionsLimitTest {
  private static Element optionsOfSize(int bytes) {
    String open = "<options xmlns=\"" + Ns.MERGING + "\"><x>";
    String close = "</x></options>";
    Element options = Xml.parse(open + "a".repeat(bytes - open.length() - close.length()) + close).getDocumentElement();
    assertEquals(bytes, Xml.serialize(options).getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
    return options;
  }

  @Test
  void optionsAtTheLimitRoundTrip() {
    Element options = optionsOfSize(MergeEngine.MAX_OPTIONS_BYTES);
    Element back = MergeEngine.unzipOptions(MergeEngine.zipHex(options));
    assertEquals(Xml.serialize(options), Xml.serialize(back));
  }

  @Test
  void optionsOverTheLimitAreRejected() {
    Element options = optionsOfSize(MergeEngine.MAX_OPTIONS_BYTES + 1);
    assertThrows(IllegalArgumentException.class, () -> MergeEngine.zipHex(options));
  }

  @Test
  void otherZipEntriesOverTheLimitAreRejected() throws Exception {
    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes)) {
      zip.putNextEntry(new java.util.zip.ZipEntry("padding"));
      zip.write(new byte[MergeEngine.MAX_OPTIONS_BYTES + 1]);
      zip.closeEntry();
      zip.putNextEntry(new java.util.zip.ZipEntry("merge-options.xml"));
      zip.write(("<options xmlns=\"" + Ns.MERGING + "\"/>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
      zip.closeEntry();
    }
    String hex = java.util.HexFormat.of().formatHex(bytes.toByteArray());
    assertThrows(IllegalStateException.class, () -> MergeEngine.unzipOptions(hex));
  }

  @Test
  void smallOtherZipEntriesAreSkipped() throws Exception {
    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes)) {
      zip.putNextEntry(new java.util.zip.ZipEntry("padding"));
      zip.write(new byte[100_000]);
      zip.closeEntry();
      zip.putNextEntry(new java.util.zip.ZipEntry("merge-options.xml"));
      zip.write(("<options xmlns=\"" + Ns.MERGING + "\"/>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
      zip.closeEntry();
    }
    Element back = MergeEngine.unzipOptions(java.util.HexFormat.of().formatHex(bytes.toByteArray()));
    assertEquals("options", back.getLocalName());
  }
}
