package org.smartmastering.matching.store;

import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Replaces spelling dictionary documents (spell:make-dictionary stored with xdmp:document-insert). */
@Service
public class DictionaryStore {
  private final JdbcTemplate jdbc;

  public DictionaryStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** fn:doc-available($dictionary) */
  public boolean exists(String uri) {
    Integer n = jdbc.queryForObject("SELECT count(*) FROM dictionaries WHERE uri = ?", Integer.class, uri);
    return n != null && n > 0;
  }

  @Transactional
  public void save(String uri, Collection<String> words) {
    // A concurrent save of the same dictionary wins; the loser keeps the winner's words.
    if (jdbc.update("INSERT INTO dictionaries(uri) VALUES (?) ON CONFLICT DO NOTHING", uri) == 0) return;
    jdbc.batchUpdate("INSERT INTO dictionary_words(uri, word) VALUES (?, ?)",
        words.stream().map(w -> new Object[] {uri, w}).toList());
  }

  public List<String> words(String uri) {
    return jdbc.queryForList("SELECT word FROM dictionary_words WHERE uri = ? ORDER BY word", String.class, uri);
  }

  @Transactional
  public void delete(String uri) {
    jdbc.update("DELETE FROM dictionaries WHERE uri = ?", uri);
  }

  @Transactional
  public void deleteAll() {
    jdbc.update("DELETE FROM dictionaries");
  }
}
