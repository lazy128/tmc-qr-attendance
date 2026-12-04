package tmc.attendance.application;

import java.time.Instant;
import java.time.YearMonth;
import java.util.Optional;

public interface TimesheetPublicationReader {
  record Publication(String period, long revision, String status, Instant updatedAt) {}

  Optional<Publication> publication(YearMonth month);
}
