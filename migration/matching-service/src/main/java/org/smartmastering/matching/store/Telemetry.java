package org.smartmastering.matching.store;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Port of telemetry.xqy: a persistent usage counter in place of xdmp:feature-metric-*. */
@Service
public class Telemetry {
  public static final String USAGE_COUNT = "smartmastering.usage.count";
  private final JdbcTemplate jdbc;

  public Telemetry(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** tel:increment */
  public void increment() {
    jdbc.update("INSERT INTO usage_metrics(name, count) VALUES (?, 1) "
        + "ON CONFLICT (name) DO UPDATE SET count = usage_metrics.count + 1", USAGE_COUNT);
  }

  /** tel:get-usage-count */
  public long getUsageCount() {
    List<Long> rows = jdbc.queryForList("SELECT count FROM usage_metrics WHERE name = ?", Long.class, USAGE_COUNT);
    return rows.isEmpty() ? 0 : rows.get(0);
  }
}
