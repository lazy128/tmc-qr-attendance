package tmc.access.application;

import tmc.access.domain.AccessRequest;

public interface VerificationStep {
  enum Phase {
    PRE_IDEMPOTENCY,
    POST_IDEMPOTENCY
  }

  default Phase phase() {
    return Phase.POST_IDEMPOTENCY;
  }

  int order();

  String name();

  default boolean applies(AccessRequest request) {
    return true;
  }

  StepResult execute(AccessRequest request, AccessContext context);
}
