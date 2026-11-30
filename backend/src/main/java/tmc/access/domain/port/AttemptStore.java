package tmc.access.domain.port;

import java.util.Optional;
import tmc.access.domain.AccessAttempt;
import tmc.access.domain.AccessRequest.BrowserScan;

public interface AttemptStore {
  void persistPrepared(AccessAttempt attempt, String jti);

  default void persistPrepared(AccessAttempt attempt, String jti, BrowserScan browserScan) {
    persistPrepared(attempt, jti);
  }

  void persistDenied(AccessAttempt attempt);

  default void auditRejection(AccessAttempt attempt) {}

  void update(AccessAttempt attempt);

  default void recordOutcome(AccessAttempt attempt) {
    update(attempt);
  }

  Optional<AccessAttempt> findAttempt(String eventId);
}
