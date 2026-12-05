package tmc.access.infrastructure.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import tmc.access.application.port.StationQrIssuanceStore;

public final class JdbcStationQrIssuanceStore implements StationQrIssuanceStore {
  private final JdbcTemplate jdbc;

  public JdbcStationQrIssuanceStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void lockIssuer(String username) {
    jdbc.queryForObject("SELECT username FROM workplace_account WHERE username=? FOR UPDATE", String.class, username);
  }

  @Override
  public long countRecentIssues(String actor, Instant since) {
    Long count = jdbc.queryForObject("""
        SELECT COUNT(*) FROM edge_audit WHERE actor=? AND action='STATION_QR_ISSUED' AND occurred_at>?
        """, Long.class, actor, since.atOffset(ZoneOffset.UTC));
    return count == null ? 0L : count;
  }
}
