package tmc.attendance.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import tmc.attendance.domain.AttendanceRecord;
import tmc.attendance.domain.TimesheetRow;

public interface TimesheetManager {
  void project(String employeeId, Instant scannedAt);

  TimesheetRow correctExit(
      String employeeId,
      LocalDate date,
      Instant exit,
      String reason,
      String actor,
      String correlation,
      Instant now
  );

  List<TimesheetRow> month(YearMonth month);

  List<AttendanceRecord> scans(String employeeId, LocalDate date);

  Optional<TimesheetCalculator.Calculation> calculate(String employeeId, LocalDate date);
}
