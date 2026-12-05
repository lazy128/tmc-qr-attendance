package tmc.access.infrastructure.persistence;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import tmc.access.application.port.SharedScanDeviceReader;

public final class JdbcSharedScanDeviceReader implements SharedScanDeviceReader {
  private final JdbcTemplate jdbc;

  public JdbcSharedScanDeviceReader(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<SharedDeviceScan> findSharedDevices(YearMonth month, String siteId, String employeeId) {
    return jdbc.query("""
        WITH scans AS (
          SELECT event_id, scan_work_date, scan_device_key, a.employee_id, a.site_id, a.scanned_at, a.direction
          FROM access_attempt a
          WHERE scan_work_date>=? AND scan_work_date<? AND scan_device_key IS NOT NULL AND decision='ALLOW'
            AND (command_state='ACKED' OR evidence IN ('PERSONAL_CHECK_IN','MANUAL_PASSAGE'))
        ), shared AS (
          SELECT scan_work_date, scan_device_key FROM scans
          GROUP BY scan_work_date, scan_device_key HAVING COUNT(DISTINCT employee_id)>1
        )
        SELECT s.*, p.full_name, w.username FROM scans s
        JOIN shared g ON g.scan_work_date=s.scan_work_date AND g.scan_device_key=s.scan_device_key
        LEFT JOIN workplace_employee p ON p.employee_id=s.employee_id
        LEFT JOIN workplace_account w ON w.employee_id=s.employee_id
        WHERE EXISTS (SELECT 1 FROM scans f
          WHERE f.scan_work_date=s.scan_work_date AND f.scan_device_key=s.scan_device_key
            AND (?='' OR f.site_id=?) AND (?='' OR f.employee_id=?))
        ORDER BY s.scan_work_date DESC, s.scan_device_key, s.scanned_at, s.event_id
        """, (row, index) -> new SharedDeviceScan(row.getString("event_id"), row.getString("scan_device_key"),
        row.getObject("scan_work_date", LocalDate.class), row.getString("employee_id"), row.getString("full_name"),
        row.getString("username"), row.getString("site_id"), row.getString("direction"),
        row.getObject("scanned_at", OffsetDateTime.class).toInstant()),
        month.atDay(1), month.plusMonths(1).atDay(1), siteId, siteId, employeeId, employeeId);
  }
}
