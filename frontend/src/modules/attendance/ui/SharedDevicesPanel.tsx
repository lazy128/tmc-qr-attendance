import { useEffect, useState } from "react";
import { errorMessage } from "../../shared/lib/error-message";
import { displayTime, siteName, workflow, type SharedDeviceScan } from "../../shared/workflow";

export function SharedDevicesPanel({
  month,
  site,
  employee,
  revision,
}: {
  month: string;
  site: string;
  employee: string;
  revision: number;
}) {
  const [scans, setScans] = useState<SharedDeviceScan[] | null>(null);
  const [error, setError] = useState("");

  useEffect(() => {
    const controller = new AbortController();
    let timer = 0;
    async function load() {
      try {
        const result = await workflow.sharedScanDevices(month, site, employee, controller.signal);
        if (controller.signal.aborted) return;
        setScans(result);
        setError("");
      } catch (cause) {
        if (!controller.signal.aborted) setError(errorMessage(cause));
      } finally {
        if (!controller.signal.aborted) timer = window.setTimeout(load, 10_000);
      }
    }
    void load();
    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [month, site, employee, revision]);

  const groups = new Map<
    string,
    { workDate: string; deviceKey: string; scans: SharedDeviceScan[] }
  >();
  for (const scan of scans ?? []) {
    const key = `${scan.workDate}/${scan.deviceKey}`;
    const group = groups.get(key);
    if (group) group.scans.push(scan);
    else groups.set(key, { workDate: scan.workDate, deviceKey: scan.deviceKey, scans: [scan] });
  }

  return (
    <section className={groups.size ? "workflow-activity-alert" : "workflow-technical"}>
      <h2>Thiết bị chấm công trùng</h2>
      {error && <p role="alert">{error}</p>}
      <p aria-live="polite">
        {scans ? `${groups.size} cảnh báo trong bộ lọc này` : "Đang kiểm tra…"}
      </p>
      {Array.from(groups, ([key, { workDate, deviceKey, scans: group }]) => {
        return (
          <details key={key} className="workflow-technical">
            <summary>
              {workDate.split("-").reverse().join("/")} · Thiết bị{" "}
              {deviceKey.slice(0, 8).toUpperCase()} ·{" "}
              {new Set(group.map((scan) => scan.employeeId)).size} tài khoản
            </summary>
            <ul className="workflow-activity-list">
              {group.map((scan) => (
                <li key={scan.eventId}>
                  <strong>
                    {scan.employeeName ?? scan.employeeId} · {scan.username ?? scan.employeeId}
                  </strong>
                  <p>
                    {displayTime(scan.scannedAt)} · {scan.direction === "ENTRY" ? "Vào" : "Ra"} ·{" "}
                    {siteName(scan.siteId)}
                  </p>
                </li>
              ))}
            </ul>
          </details>
        );
      })}
    </section>
  );
}
