package org.smartmastering.matching.store;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Port of matcher-impl/blocks-impl.xqy. The symmetric pair of match-block triples becomes two rows in
 * match_blocks.
 */
@Service
public class BlockStore {
  private final JdbcTemplate jdbc;

  public BlockStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** blocks-impl:get-blocks: URIs blocked from matching $uri; empty when $uri is absent. */
  public List<String> getBlocks(String uri) {
    if (uri == null) return List.of();
    return jdbc.queryForList("SELECT uri1 FROM match_blocks WHERE uri2 = ? ORDER BY uri1", String.class, uri);
  }

  /** blocks-impl:block-matches: block every pair among the URIs. */
  @Transactional
  public void blockMatches(List<String> uris) {
    for (int i = 0; i < uris.size(); i++) {
      for (int j = i + 1; j < uris.size(); j++) {
        blockMatch(uris.get(i), uris.get(j));
      }
    }
  }

  /** blocks-impl:block-match */
  @Transactional
  public void blockMatch(String uri1, String uri2) {
    String sql = "INSERT INTO match_blocks(uri1, uri2) VALUES (?, ?) ON CONFLICT DO NOTHING";
    jdbc.update(sql, uri1, uri2);
    jdbc.update(sql, uri2, uri1);
  }

  /** blocks-impl:allow-match: remove the block in both directions; true when one existed. */
  @Transactional
  public boolean allowMatch(String uri1, String uri2) {
    int removed = jdbc.update(
        "DELETE FROM match_blocks WHERE (uri1 = ? AND uri2 = ?) OR (uri1 = ? AND uri2 = ?)", uri1, uri2, uri2, uri1);
    return removed > 0;
  }

  /** sem:graph-delete of the default graph, as the test teardown does. */
  @Transactional
  public void deleteAll() {
    jdbc.update("DELETE FROM match_blocks");
  }
}
