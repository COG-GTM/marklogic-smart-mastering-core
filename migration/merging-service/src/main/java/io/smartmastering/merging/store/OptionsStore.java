package io.smartmastering.merging.store;

import io.smartmastering.merging.model.MergeOptions;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.w3c.dom.Element;

/** Replaces the merge options documents kept under /com.marklogic.smart-mastering/options/merging/. */
@Repository
public class OptionsStore {
  private final JdbcTemplate jdbc;

  public OptionsStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public static String uriFor(String name) {
    return Ns.MERGING_OPTIONS_DIR + name + ".xml";
  }

  /** merge-impl:save-options. */
  public void save(String name, Element options) {
    jdbc.update(
        "INSERT INTO merge_options (name, uri, content) VALUES (?, ?, ?::xml) "
            + "ON CONFLICT (name) DO UPDATE SET content = EXCLUDED.content",
        name, uriFor(name), Xml.serialize(options));
  }

  /** merge-impl:get-options($name, "xml"); null when no options are stored under the name. */
  public MergeOptions get(String name) {
    List<MergeOptions> rows = jdbc.query(
        "SELECT uri, content::text FROM merge_options WHERE name = ?",
        (rs, i) -> new MergeOptions(Xml.parse(rs.getString(2)).getDocumentElement(), rs.getString(1)), name);
    return rows.isEmpty() ? null : rows.get(0);
  }

  /** Reads options by document URI (fn:doc on the URI kept in sm:merge-options/sm:value). */
  public MergeOptions getByUri(String uri) {
    List<MergeOptions> rows = jdbc.query(
        "SELECT uri, content::text FROM merge_options WHERE uri = ?",
        (rs, i) -> new MergeOptions(Xml.parse(rs.getString(2)).getDocumentElement(), rs.getString(1)), uri);
    return rows.isEmpty() ? null : rows.get(0);
  }

  /** merge-impl:get-options("xml"): every stored set of options. */
  public List<MergeOptions> getAll() {
    return jdbc.query(
        "SELECT uri, content::text FROM merge_options ORDER BY seq",
        (rs, i) -> new MergeOptions(Xml.parse(rs.getString(2)).getDocumentElement(), rs.getString(1)));
  }

  /** merge-impl:get-option-names. */
  public List<String> names() {
    return jdbc.queryForList("SELECT name FROM merge_options ORDER BY uri COLLATE \"C\"", String.class);
  }

  public void deleteAll() {
    jdbc.update("DELETE FROM merge_options");
  }
}
