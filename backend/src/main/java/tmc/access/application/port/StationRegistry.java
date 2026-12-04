package tmc.access.application.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import tmc.access.domain.Gate;

public interface StationRegistry extends StationAuthenticator, StationScope {
  enum Status { ACTIVE, DISABLED }

  record Station(String siteId, String stationId, String gateId, Status status, Instant lastHeartbeatAt, Gate gate) {}

  String site();

  List<String> sites();

  boolean supports(String siteId);

  String assignedStation();

  List<Station> list();

  Optional<Station> find(String id);

  boolean create(String siteId, String id, String gate);

  void setGate(String id, Gate gate);

  Optional<Station> update(String id, String gate, Status status);
}
