import { useEffect, useEffectEvent, useState } from "react";
import { BadgeCheck, Clock3, QrCode, Smartphone, X } from "lucide-react";
import { ApiRequestError } from "../../shared/http/client";
import { errorMessage } from "../../shared/lib/error-message";
import { checkInCodeFromQr, employeeQrPayload, type CheckInCode } from "../../shared/lib/qr-link";
import { QrCanvas } from "../../shared/ui/QrCanvas";
import { AppPage } from "../../shared/ui/AppPage";
import { TrustedDevicesPanel } from "../../shared/ui/TrustedDevicesPanel";
import { RequireAccount } from "../../shared/ui/Auth";
import { EmployeeActivityPanel } from "./EmployeeActivityPanel";
import { EmployeeCheckIn } from "./EmployeeCheckIn";
import {
  displayTime,
  groupLabel,
  siteName,
  workflow,
  type AttendanceStatus,
  type Employee,
  type EmployeeLogin,
  type Pass,
} from "../../shared/workflow";

const phoneRefreshLeadMs = 3_000;
const kioskRefreshLeadMs = 8_000;

function qrLifetimeMs(token: string): number | undefined {
  try {
    const [, payload = ""] = token.split(".");
    const { iat, exp } = JSON.parse(atob(payload.replaceAll("-", "+").replaceAll("_", "/"))) as {
      iat?: number;
      exp?: number;
    };
    if (typeof iat === "number" && typeof exp === "number") return (exp - iat) * 1000;
  } catch {
    // Use the API expiry if timing claims are unavailable.
  }
  return undefined;
}

function EmployeePass({
  employee,
  confirmationView,
  onFinishedChange,
  onNewWorkday,
}: {
  employee: Employee;
  confirmationView: boolean;
  onFinishedChange: (finished: boolean) => void;
  onNewWorkday: () => void;
}) {
  const [qr, setQr] = useState<{ pass: Pass; deadline: number } | null>(null);
  const [liveAttendance, setLiveAttendance] = useState<AttendanceStatus | null>(null);
  const [now, setNow] = useState(0);
  const [error, setError] = useState("");
  const [revoked, setRevoked] = useState(false);
  const pass = qr?.pass;
  const today = liveAttendance;
  const confirmed = today?.status === "IN_SHIFT";
  const left = today?.status === "LEFT";
  const showQr = today !== null && !confirmationView && !left;
  const workDate = today?.workDate;
  const attendanceStatus = today?.status;

  function clearQr() {
    setQr(null);
    setError("");
    setRevoked(false);
  }

  const updateAttendance = useEffectEvent((latest: AttendanceStatus) => {
    if (workDate && workDate !== latest.workDate) onNewWorkday();
    if (workDate !== latest.workDate || attendanceStatus !== latest.status) clearQr();
    setLiveAttendance(latest);
    onFinishedChange(latest.status === "LEFT");
  });
  const fetchPass = useEffectEvent(async (signal: AbortSignal) => {
    const requestedAt = performance.now();
    try {
      const issued = await workflow.pass(signal);
      if (signal.aborted) return;
      if (issued.employeeId !== employee.id) {
        setQr(null);
        window.dispatchEvent(new Event("tmc-session-changed"));
        return;
      }
      if (issued.workDate !== workDate || issued.status !== attendanceStatus) {
        updateAttendance(issued);
        return;
      }
      const receivedAt = performance.now();
      const lifetime = qrLifetimeMs(issued.token);
      // The signed timestamps are rounded down to seconds. Budget for that and the request time.
      const deadline =
        lifetime !== undefined
          ? requestedAt + lifetime - 1000
          : receivedAt + (Date.parse(issued.expiresAt) - Date.now());
      setNow(receivedAt);
      setQr({
        pass: issued,
        deadline,
      });
    } catch (cause) {
      if (signal.aborted) return;
      if (cause instanceof ApiRequestError && cause.code === "REVOKED") {
        setQr(null);
        setRevoked(true);
      } else {
        setError(errorMessage(cause));
      }
    }
  });
  const deadline = qr?.deadline;
  const payload = pass ? employeeQrPayload(pass.token, window.location.origin) : "";
  const phoneLink = payload.startsWith("http");
  const refreshLead = phoneLink ? phoneRefreshLeadMs : kioskRefreshLeadMs;
  useEffect(() => {
    if (!showQr || revoked || error) return;
    const controller = new AbortController();
    let timer: number | undefined;
    if (deadline === undefined) {
      void fetchPass(controller.signal);
    } else {
      const delay = Math.max(1000, deadline - performance.now() - refreshLead);
      timer = window.setTimeout(() => void fetchPass(controller.signal), delay);
    }
    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- React 19 useEffectEvent callback is intentionally omitted.
  }, [employee.id, deadline, refreshLead, error, revoked, showQr, workDate, attendanceStatus]);
  useEffect(() => {
    if (deadline === undefined) return;
    const timer = window.setInterval(() => setNow(performance.now()), 250);
    return () => window.clearInterval(timer);
  }, [deadline]);
  useEffect(() => {
    const controller = new AbortController();
    let timer: number | undefined;
    async function refreshAttendance() {
      try {
        const latest = await workflow.attendance(controller.signal);
        if (controller.signal.aborted) return;
        if (latest.employeeId !== employee.id) {
          setQr(null);
          window.dispatchEvent(new Event("tmc-session-changed"));
          return;
        }
        updateAttendance(latest);
      } catch {
        // Keep the latest known attendance while the connection recovers.
      } finally {
        if (!controller.signal.aborted) timer = window.setTimeout(refreshAttendance, 2000);
      }
    }
    void refreshAttendance();
    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- React 19 useEffectEvent callback is intentionally omitted.
  }, [employee.id]);
  const remainingMs = Math.max(0, (deadline ?? now) - now);
  const remaining = Math.ceil(remainingMs / 1000);
  const canScan = remainingMs > 0;
  const countdown =
    remaining >= 60
      ? `${Math.floor(remaining / 60)} phút ${remaining % 60} giây`
      : `${remaining} giây`;
  const status = revoked
    ? "Đã thu hồi"
    : remainingMs > refreshLead
      ? "Còn hiệu lực"
      : remaining > 0
        ? "Đang làm mới…"
        : pass
          ? "Đã hết hạn"
          : error
            ? "Chưa có mã"
            : "Đang tạo mã…";
  const attendance =
    today?.status === "IN_SHIFT"
      ? "Đã ghi nhận giờ vào"
      : today?.status === "LEFT"
        ? "Đã ghi nhận giờ ra"
        : today?.status === "BETWEEN_PAIRS"
          ? "Đã ghi nhận giờ ra · Có thể vào ca tiếp"
          : today
            ? "Chưa vào"
            : "Đang kiểm tra";
  return (
    <div className="workflow-pass-content">
      <div className="workflow-person">
        <BadgeCheck aria-hidden="true" />
        <div>
          <h2>{employee.name}</h2>
          <p>
            {employee.id} · {groupLabel[employee.accessGroup]}
          </p>
          <p>Chi nhánh được phân công · {siteName(employee.siteId)}</p>
        </div>
      </div>
      <div className="workflow-today" role="status">
        <Clock3 aria-hidden="true" />
        <div>
          <h3>Ca hôm nay</h3>
          {today?.workDate && <p>{today.workDate.split("-").reverse().join("/")}</p>}
          <strong>{attendance}</strong>
          {today?.lastEntry && (
            <p>
              Giờ vào {displayTime(today.lastEntry)}
              {(today.status === "LEFT" || today.status === "BETWEEN_PAIRS") && today.lastExit
                ? ` · Giờ ra ${displayTime(today.lastExit)}`
                : ""}
            </p>
          )}
          {left && <p>Đã kết thúc ngày công.</p>}
        </div>
      </div>
      {!confirmationView && confirmed && (
        <div className="workflow-today">
          <BadgeCheck aria-hidden="true" />
          <strong>Đã xác nhận chấm công</strong>
        </div>
      )}
      {showQr && (
        <>
          <h3>QR chấm công {confirmed ? "ra" : "vào"}</h3>
          <div className="workflow-qr">
            {pass && canScan ? (
              <QrCanvas key={pass.token} payload={payload} label="Mã QR truy cập" />
            ) : (
              <div className="workflow-qr-empty">
                <QrCode size={52} />
                <span>{status}</span>
              </div>
            )}
          </div>
          <div className="workflow-qr-status">
            <span className={revoked ? "workflow-pill danger" : "workflow-pill"}>{status}</span>
            {canScan && <strong>{countdown}</strong>}
          </div>
          {canScan && (
            <p className="workflow-qr-hint">
              {phoneLink
                ? `Dùng Camera điện thoại và cùng tài khoản TMC để tự ghi giờ ${confirmed ? "ra" : "vào"}.`
                : "Trên điện thoại, dùng mục Quét QR chấm công và đăng nhập cùng tài khoản TMC."}
            </p>
          )}
          {error && (
            <div className="grid gap-2">
              <p className="workflow-error" role="alert">
                {error}
              </p>
              <button
                className="workflow-button secondary"
                onClick={() => {
                  setQr(null);
                  setError("");
                }}
              >
                Thử lại
              </button>
            </div>
          )}
        </>
      )}
    </div>
  );
}

export function EmployeePage() {
  const [linkedCode, setLinkedCode] = useState<CheckInCode | null>(null);
  const [confirmationView, setConfirmationView] = useState(false);
  useEffect(() => {
    function readLink() {
      const code = checkInCodeFromQr(window.location.href);
      if (!code) return;
      setLinkedCode(code);
      setConfirmationView(true);
      window.history.replaceState(
        window.history.state,
        "",
        window.location.pathname + window.location.search,
      );
    }
    readLink();
    window.addEventListener("hashchange", readLink);
    return () => window.removeEventListener("hashchange", readLink);
  }, []);
  return (
    <AppPage title="Chấm công cá nhân">
      <RequireAccount
        roles={["EMPLOYEE", "MANAGER"]}
        loginHint={
          linkedCode?.kind === "personal"
            ? "Đăng nhập bằng cùng tài khoản nhân viên đang mở mã QR trên máy tính."
            : linkedCode
              ? "Đăng nhập tài khoản nhân viên để xác nhận chấm công tại cổng."
              : ""
        }
      >
        {(account) => (
          <EmployeeProfile
            key={account.username}
            employeeId={account.employeeId}
            linkedCode={linkedCode}
            confirmationView={confirmationView}
            clearLink={() => setLinkedCode(null)}
            onNewWorkday={() => {
              setLinkedCode(null);
              setConfirmationView(false);
            }}
          />
        )}
      </RequireAccount>
    </AppPage>
  );
}

function EmployeeProfile({
  employeeId,
  linkedCode,
  confirmationView,
  clearLink,
  onNewWorkday,
}: {
  employeeId: string | null;
  linkedCode: CheckInCode | null;
  confirmationView: boolean;
  clearLink: () => void;
  onNewWorkday: () => void;
}) {
  const [employee, setEmployee] = useState<Employee | null>(null);
  const [error, setError] = useState("");
  const [reload, setReload] = useState(0);
  const [qrRevision, setQrRevision] = useState(0);
  const [finished, setFinished] = useState<boolean | null>(null);
  const [phoneLogin, setPhoneLogin] = useState<EmployeeLogin | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    workflow
      .employee(controller.signal)
      .then((person) => {
        if (controller.signal.aborted) return;
        if (person.id !== employeeId) {
          window.dispatchEvent(new Event("tmc-session-changed"));
          return;
        }
        setEmployee(person);
      })
      .catch((cause) => {
        if (!controller.signal.aborted) setError(errorMessage(cause));
      });
    return () => controller.abort();
  }, [employeeId, reload]);
  return (
    <div className="grid gap-4">
      <div className="order-first empty:hidden" aria-live="polite">
        {phoneLogin && !confirmationView && (
          <div className="workflow-today">
            <Smartphone aria-hidden="true" />
            <div className="min-w-0 flex-1">
              <strong>Đăng nhập điện thoại thành công</strong>
              <p>
                {phoneLogin.deviceName || phoneLogin.deviceLabel} ·{" "}
                {displayTime(phoneLogin.signedInAt)}
              </p>
            </div>
            <button
              type="button"
              className="workflow-button secondary"
              aria-label="Đóng thông báo đăng nhập"
              onClick={() => setPhoneLogin(null)}
            >
              <X size={18} aria-hidden="true" />
            </button>
          </div>
        )}
      </div>
      {employee && (finished === false || confirmationView) && (
        <EmployeeCheckIn
          key={confirmationView ? "confirmation" : "scan"}
          linkedCode={linkedCode}
          confirmationView={confirmationView}
          finished={finished === true}
          clearLink={clearLink}
          onRecorded={() => setQrRevision((revision) => revision + 1)}
        />
      )}
      <section className={`workflow-card workflow-pass${confirmationView ? "" : " order-first"}`}>
        {error && (
          <div className="grid gap-2">
            <p role="alert" className="workflow-error">
              {error}
            </p>
            <button
              className="workflow-button"
              onClick={() => {
                setError("");
                setReload((value) => value + 1);
              }}
            >
              Thử lại
            </button>
          </div>
        )}
        {!error && !employee && <p role="status">Đang tải hồ sơ…</p>}
        {employee && (
          <EmployeePass
            key={`${employee.id}-${qrRevision}`}
            employee={employee}
            confirmationView={confirmationView}
            onFinishedChange={setFinished}
            onNewWorkday={onNewWorkday}
          />
        )}
      </section>
      {employee && <TrustedDevicesPanel className="workflow-card workflow-pass" />}
      {employee && (
        <EmployeeActivityPanel
          employeeId={employee.id}
          onPhoneLogin={setPhoneLogin}
          onSessionsClosed={() => setQrRevision((revision) => revision + 1)}
        />
      )}
    </div>
  );
}
