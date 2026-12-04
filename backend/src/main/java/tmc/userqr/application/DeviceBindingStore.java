package tmc.userqr.application;

import java.util.Optional;
import tmc.access.domain.port.Credential;

public interface DeviceBindingStore {
  String enroll(Credential credential);

  Optional<String> deviceHash(String credentialId, String proof);

  Optional<String> registeredDeviceHash(String credentialId);
}
