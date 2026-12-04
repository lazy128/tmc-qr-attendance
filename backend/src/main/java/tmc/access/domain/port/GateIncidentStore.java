package tmc.access.domain.port;

import java.time.Instant;
import java.util.List;
import tmc.access.domain.AccessAttempt;

public interface GateIncidentStore {
  List<AccessAttempt> gateIncidents(String stationId);

  boolean reviewGateIncident(
      String eventId,
      boolean passed,
      String note,
      String actor,
      String correlationId,
      Instant at
  );
}
