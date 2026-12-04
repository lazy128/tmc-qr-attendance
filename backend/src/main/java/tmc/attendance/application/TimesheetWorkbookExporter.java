package tmc.attendance.application;

import java.io.IOException;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.List;
import tmc.attendance.domain.TimesheetRow;

public interface TimesheetWorkbookExporter {
  byte[] export(List<TimesheetRow> rows) throws IOException;

  Path file(YearMonth month);
}
