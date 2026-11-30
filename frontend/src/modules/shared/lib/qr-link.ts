const checkInPath = "/employee";
const stationFragment = "#station=";
const personalFragment = "#personal=";

function phoneQrLink(path: string, fragment: string, origin: string) {
  for (const base of [import.meta.env["VITE_QR_SCAN_ORIGIN"], origin]) {
    if (!base) continue;
    try {
      const link = new URL(path, base);
      const localOnly = /^(localhost|.*\.localhost|127\..*|0\.0\.0\.0|\[::1?\])$/.test(
        link.hostname.replace(/\.$/, ""),
      );
      if (localOnly || (link.protocol !== "http:" && link.protocol !== "https:")) continue;
      link.hash = fragment;
      return link.href;
    } catch {
      // Try the current page when the configured scan address is invalid.
    }
  }
  return undefined;
}

export function employeeQrPayload(token: string, origin: string) {
  return phoneQrLink(checkInPath, personalFragment + token, origin) ?? `tmc1:${token}`;
}

export function stationQrPayload(code: string, origin: string) {
  return phoneQrLink(checkInPath, stationFragment + code, origin) ?? `tmc-station:${code}`;
}

function fromQrLink(code: string, path: string, fragment: string) {
  if (!/^https?:\/\//i.test(code)) return undefined;
  try {
    const link = new URL(code);
    if (link.pathname === path && link.hash.startsWith(fragment)) {
      return link.hash.slice(fragment.length);
    }
  } catch {
    // A malformed URL is handled by token validation.
  }
  return undefined;
}

export function personalTokenFromQr(code: string) {
  return code.startsWith("tmc1:") ? code.slice(5) : fromQrLink(code, checkInPath, personalFragment);
}

export function stationCodeFromQr(code: string) {
  const prefix = "tmc-station:";
  return code.startsWith(prefix)
    ? code.slice(prefix.length)
    : fromQrLink(code, checkInPath, stationFragment);
}

export type CheckInCode = { kind: "personal" | "station"; code: string };

export function checkInCodeFromQr(raw: string): CheckInCode | null {
  const personal = personalTokenFromQr(raw);
  if (personal) return { kind: "personal", code: personal };
  const station = stationCodeFromQr(raw);
  return station ? { kind: "station", code: station } : null;
}
