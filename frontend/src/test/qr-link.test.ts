import { afterEach, expect, it, vi } from "vitest";
import {
  checkInCodeFromQr,
  employeeQrPayload,
  stationQrPayload,
  personalTokenFromQr,
} from "../modules/shared/lib/qr-link";

afterEach(() => vi.unstubAllEnvs());

it("encodes both desktop QR types as links to the configured phone server", () => {
  vi.stubEnv("VITE_QR_SCAN_ORIGIN", "https://192.168.1.25:5176");
  const desktop = "http://127.0.0.1:5173";
  const personal = employeeQrPayload("employee-token", desktop);
  const station = stationQrPayload("station-token", desktop);

  expect(personal).toBe("https://192.168.1.25:5176/employee#personal=employee-token");
  expect(station).toBe("https://192.168.1.25:5176/employee#station=station-token");
  expect(personalTokenFromQr(personal)).toBe("employee-token");
  expect(checkInCodeFromQr(station)).toEqual({ kind: "station", code: "station-token" });
});

it.each(["invalid", "http://localhost:5173", "http://0.0.0.0:5176"])(
  "uses the loaded LAN origin when the configured scan address is %s",
  (configured) => {
    vi.stubEnv("VITE_QR_SCAN_ORIGIN", configured);
    expect(employeeQrPayload("token", "https://192.168.1.25:5176")).toBe(
      "https://192.168.1.25:5176/employee#personal=token",
    );
  },
);

it("keeps local-only codes readable by the in-app scanner", () => {
  vi.stubEnv("VITE_QR_SCAN_ORIGIN", "");
  expect(employeeQrPayload("token", "http://127.0.0.1:5173")).toBe("tmc1:token");
  expect(checkInCodeFromQr(stationQrPayload("code", "http://127.0.0.1:5173"))).toEqual({
    kind: "station",
    code: "code",
  });
});
