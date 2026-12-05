package tmc.access.application.port;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

public interface SharedScanDeviceReader {
  record SharedDeviceScan(
      String eventId,
      String deviceKey,
      LocalDate workDate,
      String employeeId,
      String employeeName,
      String username,
      String siteId,
      String direction,
      Instant scannedAt
  ) {}

  List<SharedDeviceScan> findSharedDevices(YearMonth month, String siteId, String employeeId);
}
