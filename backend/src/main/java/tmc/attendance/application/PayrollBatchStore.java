package tmc.attendance.application;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

public interface PayrollBatchStore {
  record Batch(int number, int rows, Instant createdAt) {}

  record History(int pendingRows, List<Batch> batches) {}

  History history(YearMonth period);

  Optional<Batch> capture(YearMonth period, String actor, String correlation, Instant now);

  Optional<String> csv(YearMonth period, int number);
}
