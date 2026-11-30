package tmc.access.application.step;

import tmc.access.application.AccessContext;
import tmc.access.application.StepResult;
import tmc.access.application.VerificationStep;
import tmc.access.domain.AccessAttempt;
import tmc.access.domain.AntiPassbackException;
import tmc.access.domain.AccessRequest;
import tmc.access.domain.CredentialChangedException;
import tmc.access.domain.AccessStates.Channel;
import tmc.access.domain.AccessStates.Command;
import tmc.access.domain.AccessStates.Evidence;
import tmc.access.domain.AccessStates.Decision;
import tmc.access.domain.AccessStates.Passage;
import tmc.access.domain.AccessStates.Reason;
import tmc.access.domain.PersonalSelfLimitException;
import tmc.access.domain.ReplayDetectedException;
import tmc.access.domain.port.AttemptStore;
import tmc.shared.clock.ClockProvider;

public final class PersistAndConsumeStep implements VerificationStep {
  private final AttemptStore attempts;
  private final ClockProvider clock;
  private final boolean sensorConfigured;

  public PersistAndConsumeStep(AttemptStore attempts, ClockProvider clock, boolean sensorConfigured) {
    this.attempts = attempts;
    this.clock = clock;
    this.sensorConfigured = sensorConfigured;
  }

  @Override
  public int order() {
    return 70;
  }

  @Override
  public String name() {
    return "PersistAndConsume";
  }

  @Override
  public StepResult execute(AccessRequest request, AccessContext context) {
    var claims = context.claims;
    boolean selfReported = request.channel() == Channel.PERSONAL_SELF;
    boolean personalQr = request.channel() == Channel.PERSONAL_QR;
    boolean sendsCommand = !selfReported && !personalQr;
    var attempt = new AccessAttempt(
        request.eventId(),
        request.correlationId(),
        context.employeeId,
        request.siteId(),
        request.stationId(),
        request.direction(),
        request.scannedAt(),
        clock.now(),
        claims.credentialId(),
        claims.version(),
        claims.jti(),
        Decision.ALLOW,
        null,
        sendsCommand ? Command.SENT : Command.NOT_SENT,
        sensorConfigured && sendsCommand ? Passage.UNCONFIRMED : Passage.NOT_AVAILABLE,
        false,
        personalQr ? Evidence.PERSONAL_CHECK_IN : selfReported ? Evidence.SELF_REPORTED : null,
        false,
        context.attendanceGate,
        request.channel()
    );
    try {
      attempts.persistPrepared(attempt, claims.jti(), request.browserScan());
      context.attempt = attempt;
      context.persisted = true;
      return StepResult.ok();
    } catch (PersonalSelfLimitException limit) {
      return StepResult.deny(Reason.PERSONAL_SELF_LIMIT);
    } catch (ReplayDetectedException replay) {
      return StepResult.deny(Reason.REPLAY);
    } catch (AntiPassbackException denied) {
      return StepResult.deny(denied.reason());
    } catch (CredentialChangedException changed) {
      return StepResult.deny(changed.reason());
    } catch (RuntimeException persistFailed) {
      return StepResult.deny(Reason.PERSIST_FAILED);
    }
  }
}
