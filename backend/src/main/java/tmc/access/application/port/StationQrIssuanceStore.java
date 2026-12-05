package tmc.access.application.port;

import java.time.Instant;

public interface StationQrIssuanceStore {
  void lockIssuer(String username);

  long countRecentIssues(String actor, Instant since);
}
