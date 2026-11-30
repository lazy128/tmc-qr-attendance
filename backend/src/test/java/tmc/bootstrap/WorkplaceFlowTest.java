package tmc.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tmc.shared.auth.StationQrTokens;

class WorkplaceFlowTest {
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String INITIAL = "Test-initial-1234";
  private static final String PASSWORD = "Test-replaced-5678";
  private static final String ENTRY = "BD-G01";
  @TempDir Path temporary;
  private String base;
  private ObjectMapper json;

  @Test
  void personalQrRecordsOnePairForItsSignedInOwnerWithoutAStationOperator() throws Exception {
    byte[] key = new byte[32];
    new SecureRandom().nextBytes(key);
    try (var app = (ServletWebServerApplicationContext) new SpringApplicationBuilder(EdgeApplication.class)
        .run("--spring.profiles.active=workplace", "--server.port=0",
            "--spring.datasource.url=jdbc:h2:mem:personal_check_in",
            "--spring.datasource.username=sa", "--spring.datasource.password=",
            "--TMC_SESSION_KEY=" + Base64.getEncoder().encodeToString(key), "--TMC_ADMIN_PASSWORD=" + INITIAL)) {
      base = "http://127.0.0.1:" + app.getWebServer().getPort();
      json = app.getBean(ObjectMapper.class);
      var jdbc = app.getBean(JdbcTemplate.class);
      var admin = activate("admin", "/workplace/v1/accounts");
      create(admin, user("owner", "NV211", "Nhân viên có mã", "SITE-BD"));
      create(admin, user("other", "NV212", "Nhân viên khác", "SITE-BD"));
      var desktop = activate("owner", "/workplace/v1/me/employee");
      var phone = cookie(login("owner", PASSWORD));
      var other = activate("other", "/workplace/v1/me/employee");

      var namePath = "/auth/v1/device-name";
      var desktopName = send("PATCH", namePath, desktop, Map.of("name", "MacBook ca sáng"));
      assertThat(desktopName.statusCode()).isEqualTo(204);
      assertThat(cookie(desktopName)).startsWith("tmc_device=");
      assertThat(send("PATCH", namePath, phone, Map.of("name", "iPhone của tôi")).statusCode()).isEqualTo(204);
      assertThat(send("PATCH", namePath, desktop.split(";", 2)[0], Map.of("name", "Cookie thiếu")).statusCode())
          .isEqualTo(401);
      var nextLogin = HTTP.send(request("/auth/v1/login", cookie(desktopName))
          .header("X-TMC-Client-IP", "203.0.113.20").header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("username", "owner", "password", PASSWORD))))
          .build(), HttpResponse.BodyHandlers.ofString());
      assertThat(nextLogin.statusCode()).isEqualTo(200);
      var activityPath = "/workplace/v1/me/activity";
      var desktopActivity = data(send("GET", activityPath, cookie(nextLogin), null));
      assertThat(desktopActivity.path("currentDeviceName").asText()).isEqualTo("MacBook ca sáng");
      assertThat(desktopActivity.path("recentLogins").get(0).path("clientIp").asText()).isEqualTo("127.0.0.1");
      var desktopCodes = new java.util.ArrayList<String>();
      for (var entry : desktopActivity.path("recentLogins")) {
        if ("MacBook ca sáng".equals(entry.path("deviceName").asText())) desktopCodes.add(entry.path("deviceCode").asText());
      }
      assertThat(desktopCodes).hasSize(3).allMatch(code -> code.matches("[0-9A-F]{8}"));
      assertThat(new java.util.HashSet<>(desktopCodes)).hasSize(1);
      assertThat(data(send("GET", activityPath, phone, null)).path("currentDeviceName").asText()).isEqualTo("iPhone của tôi");
      assertThat(send("GET", activityPath, other, null).body()).doesNotContain("MacBook ca sáng", "iPhone của tôi");

      String personal = "/workplace/v1/me/check-in/personal";
      assertThat(send("POST", "/workplace/v1/me/qr", phone, null).statusCode()).isEqualTo(403);
      var issued = send("POST", "/workplace/v1/me/qr", desktop, Map.of("direction", "EXIT"));
      assertThat(issued.statusCode()).isEqualTo(200);
      String token = data(issued).path("token").asText();
      var claims = json.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
      assertThat(claims.path("exp").asLong() - claims.path("iat").asLong()).isEqualTo(60);
      assertThat(claims.path("dir").asText()).isEqualTo("ENTRY");
      var duplicateEntry = personalPayload(desktop);
      var body = Map.of("code", token, "employeeId", "NV212", "siteId", "SITE-LA");
      assertThat(send("POST", personal, null, body).statusCode()).isEqualTo(401);
      var mismatch = send("POST", personal, other, body);
      assertThat(mismatch.statusCode()).isEqualTo(403);
      assertThat(data(mismatch).path("code").asText()).isEqualTo("QR_OWNER_MISMATCH");

      var in = send("POST", personal, phone, body);
      assertThat(in.statusCode()).as(in.body()).isEqualTo(200);
      var acceptedEntry = data(in);
      assertThat(acceptedEntry.path("command").asText()).isEqualTo("NOT_SENT");
      assertThat(acceptedEntry.path("evidence").asText()).isEqualTo("PERSONAL_CHECK_IN");
      assertThat(acceptedEntry.path("direction").asText()).isEqualTo("ENTRY");
      assertThat(data(send("POST", personal, phone, body))).isEqualTo(acceptedEntry);
      assertThat(data(send("POST", personal, phone, duplicateEntry)).path("reasonCode").asText())
          .isEqualTo("ANTI_PASSBACK");
      var status = "/workplace/v1/me/check-in/status/" + acceptedEntry.path("eventId").asText();
      assertThat(data(send("GET", status, phone, null))).isEqualTo(acceptedEntry);
      assertThat(send("GET", status, other, null).statusCode()).isEqualTo(404);
      for (int i = 0; i < 80 && accepted(jdbc) < 1; i++) Thread.sleep(100);
      assertThat(accepted(jdbc)).isEqualTo(1);
      assertThat(data(send("GET", "/workplace/v1/me/attendance", desktop, null)).path("status").asText())
          .isEqualTo("IN_SHIFT");

      var exit = personalPayload(desktop);
      var otherExit = personalPayload(desktop);
      var calls = List.of(sendPersonalAsync(personal, phone, exit), sendPersonalAsync(personal, desktop, otherExit));
      var outcomes = List.of(data(calls.get(0).join()), data(calls.get(1).join()));
      assertThat(outcomes).extracting(result -> result.path("decision").asText()).containsExactlyInAnyOrder("ALLOW", "DENY");
      var acceptedExit = outcomes.stream().filter(result -> result.path("decision").asText().equals("ALLOW")).findFirst().orElseThrow();
      assertThat(acceptedExit.path("direction").asText()).isEqualTo("EXIT");
      assertThat(acceptedExit.path("evidence").asText()).isEqualTo("PERSONAL_CHECK_IN");
      assertThat(data(send("POST", personal, phone, duplicateEntry)).path("decision").asText()).isEqualTo("DENY");
      for (int i = 0; i < 80 && accepted(jdbc) < 2; i++) Thread.sleep(100);
      assertThat(accepted(jdbc)).isEqualTo(2);
      assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_record WHERE eligible=TRUE AND hr_review=TRUE", Integer.class)).isZero();
      var closed = data(send("GET", "/workplace/v1/me/attendance", desktop, null));
      assertThat(closed.path("status").asText()).isEqualTo("LEFT");
      assertThat(closed.path("lastEntry").asText()).isEqualTo(acceptedEntry.path("scannedAt").asText());
      assertThat(closed.path("lastExit").asText()).isEqualTo(acceptedExit.path("scannedAt").asText());
      assertThat(send("POST", "/workplace/v1/me/qr", desktop, null).statusCode()).isEqualTo(409);

      var workDate = java.time.LocalDate.parse(closed.path("workDate").asText());
      var sharedDevices = "/workplace/v1/admin/shared-scan-devices?month=" + YearMonth.from(workDate);
      assertThat(data(send("GET", sharedDevices, admin, null)).isEmpty()).isTrue();
      assertThat(send("GET", sharedDevices, desktop, null).statusCode()).isEqualTo(403);

      var sharedPhoneLogin = send("POST", "/auth/v1/login", deviceCookie(phone),
          Map.of("username", "other", "password", PASSWORD));
      assertThat(sharedPhoneLogin.statusCode()).isEqualTo(200);
      var sharedPhone = cookie(sharedPhoneLogin);
      assertThat(deviceCookie(sharedPhone)).isEqualTo(deviceCookie(phone));
      var otherQr = personalPayload(other);
      var second = data(send("POST", personal, sharedPhone, otherQr));
      assertThat(second.path("evidence").asText()).isEqualTo("PERSONAL_CHECK_IN");
      assertThat(data(send("POST", personal, other, otherQr))).isEqualTo(second);

      var warnings = data(send("GET", sharedDevices + "&siteId=SITE-BD&employeeId=NV212", admin, null));
      assertThat(warnings.isArray()).isTrue();
      assertThat(warnings).extracting(row -> row.path("username").asText()).contains("owner", "other");
      assertThat(warnings).extracting(row -> row.path("eventId").asText()).containsOnlyOnce(second.path("eventId").asText());
      assertThat(warnings).extracting(row -> row.path("workDate").asText()).containsOnly(workDate.toString());
      assertThat(warnings).extracting(row -> row.path("deviceKey").asText()).containsOnly(warnings.get(0).path("deviceKey").asText());
      assertThat(warnings.toString()).doesNotContain(deviceCookie(phone).split("=", 2)[1]);
      assertThat(data(send("GET", sharedDevices + "&siteId=SITE-LA", admin, null)).isEmpty()).isTrue();
    }
  }

  @Test
  void employeesScanTheSameStationQrUsingTheirOwnSessionsAndRetriesKeepOneAttendanceRecord() throws Exception {
    byte[] key = new byte[32];
    new SecureRandom().nextBytes(key);
    try (var app = (ServletWebServerApplicationContext) new SpringApplicationBuilder(EdgeApplication.class)
        .run("--spring.profiles.active=workplace", "--server.port=0",
            "--spring.datasource.url=jdbc:h2:mem:station_check_in",
            "--spring.datasource.username=sa", "--spring.datasource.password=",
            "--TMC_SESSION_KEY=" + Base64.getEncoder().encodeToString(key), "--TMC_ADMIN_PASSWORD=" + INITIAL)) {
      base = "http://127.0.0.1:" + app.getWebServer().getPort();
      json = app.getBean(ObjectMapper.class);
      var jdbc = app.getBean(JdbcTemplate.class);
      var admin = activate("admin", "/workplace/v1/accounts");
      create(admin, user("firstbdu", "NV201", "Nhân viên Một", "SITE-BD"));
      create(admin, user("secondbdu", "NV202", "Nhân viên Hai", "SITE-BD"));
      create(admin, user("coworkerla", "NV203", "Nhân viên Long An", "SITE-LA"));
      assertThat(send("POST", "/workplace/v1/accounts", admin,
          Map.of("username", "legacy-role", "password", INITIAL, "role", "GUARD", "stationId", ENTRY)).statusCode()).isEqualTo(400);
      create(admin, Map.of("username", "stationhr", "password", INITIAL, "role", "HR"));
      var firstDesktop = activate("firstbdu", "/workplace/v1/me/employee");
      var firstPhone = cookie(login("firstbdu", PASSWORD));
      var secondPhone = activate("secondbdu", "/workplace/v1/me/employee");
      var longAn = activate("coworkerla", "/workplace/v1/me/employee");
      var hr = activate("stationhr", "/attendance/v1/timesheets/employees");
      String checkIn = "/workplace/v1/me/check-in";
      assertThat(data(send("POST", checkIn, firstPhone, Map.of("code", "unused"))).path("code").asText())
          .isEqualTo("DEVICE_NOT_TRUSTED");
      String devices = "/workplace/v1/me/devices";
      String hrDevices = "/workplace/v1/hr/employees/NV201/devices";
      assertThat(send("PATCH", devices + "/" + browserReference(firstPhone), firstPhone, Map.of("trusted", true))
          .statusCode()).isEqualTo(403);
      assertThat(send("GET", hrDevices, secondPhone, null).statusCode()).isEqualTo(403);
      approve(firstDesktop, firstPhone, devices);
      var tablet = cookie(login("firstbdu", PASSWORD));
      var extra = cookie(login("firstbdu", PASSWORD));
      approve(hr, tablet, hrDevices);
      assertThat(data(send("PATCH", hrDevices + "/" + browserReference(extra), hr, Map.of("trusted", true)))
          .path("code").asText()).isEqualTo("DEVICE_LIMIT");
      assertThat(send("PATCH", hrDevices + "/" + browserReference(tablet), hr, Map.of("trusted", false))
          .statusCode()).isEqualTo(204);
      assertThat(data(send("POST", checkIn, tablet, Map.of("code", "unused"))).path("code").asText())
          .isEqualTo("DEVICE_NOT_TRUSTED");
      assertThat(jdbc.queryForObject("""
          SELECT COUNT(*) FROM edge_audit WHERE actor='stationhr' AND action IN ('DEVICE_TRUST_GRANTED','DEVICE_TRUST_REVOKED')
          """, Integer.class)).isEqualTo(2);
      String entryQr = "/workplace/v1/stations/" + ENTRY + "/qr/ENTRY";
      assertThat(send("POST", entryQr, firstPhone, null).statusCode()).isEqualTo(403);
      var old = app.getBean(StationQrTokens.class).issue(ENTRY, "SITE-BD", "ENTRY", Instant.now().minusSeconds(16));
      var expired = send("POST", checkIn, firstPhone, Map.of("code", old.code()));
      assertThat(expired.statusCode()).isEqualTo(409);
      assertThat(data(expired).path("code").asText()).isEqualTo("TOKEN_EXPIRED");

      jdbc.update("""
          INSERT INTO access_attempt(event_id, employee_id, site_id, station_id, scanned_at, received_at,
            direction, decision, command_state, passage_state, channel)
          VALUES ('incident-BD','NV201','SITE-BD','BD-G01',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,
            'ENTRY','ALLOW','EXPIRED','NOT_AVAILABLE','STATION_QR'),
            ('incident-LA','NV203','SITE-LA','LA-G01',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,
            'ENTRY','ALLOW','EXPIRED','NOT_AVAILABLE','STATION_QR')
          """);
      String queue = "/gates/v1/incidents";
      assertThat(send("GET", queue, firstDesktop, null).statusCode()).isEqualTo(403);
      assertThat(send("GET", queue, hr, null).body()).contains("incident-BD", "incident-LA");
      assertThat(send("GET", checkIn + "/status/incident-BD", longAn, null).statusCode()).isEqualTo(404);
      assertThat(data(send("GET", checkIn + "/status/incident-BD", firstPhone, null)).path("command").asText())
          .isEqualTo("EXPIRED");
      var review = Map.of("passed", false, "note", "Đối chiếu với bảo vệ tại cổng.");
      assertThat(send("POST", queue + "/incident-BD/review", hr, review).statusCode()).isEqualTo(204);
      assertThat(send("POST", queue + "/incident-BD/review", hr, review).statusCode()).isEqualTo(409);
      assertThat(data(send("GET", checkIn + "/status/incident-BD", firstPhone, null)).path("evidence").asText())
          .isEqualTo("MANUAL_NO_PASSAGE");

      var issued = send("POST", entryQr, admin, null);
      assertThat(issued.statusCode()).isEqualTo(200);
      String code = data(issued).path("code").asText();
      assertThat(send("POST", checkIn, null, Map.of("code", code)).statusCode()).isEqualTo(401);
      assertThat(send("POST", checkIn, longAn, Map.of("code", code)).statusCode()).isEqualTo(403);
      assertThat(send("POST", checkIn, firstPhone, Map.of("code", code + "x")).statusCode()).isEqualTo(400);
      var firstBody = Map.of("code", code, "employeeId", "NV203", "direction", "EXIT");
      var first = send("POST", checkIn, firstPhone, firstBody);
      assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
      assertThat(data(first).path("decision").asText()).isEqualTo("ALLOW");
      assertThat(data(first).path("direction").asText()).isEqualTo("ENTRY");
      assertThat(data(send("POST", checkIn, firstDesktop, firstBody))).isEqualTo(data(first));
      assertThat(data(send("POST", checkIn, secondPhone, Map.of("code", code))).path("decision").asText())
          .isEqualTo("ALLOW");
      for (int attempt = 0; attempt < 80 && accepted(jdbc) != 2; attempt++) Thread.sleep(100);
      assertThat(accepted(jdbc)).isEqualTo(2);
      assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM access_attempt WHERE channel='STATION_QR' AND command_state='ACKED'",
          Integer.class)).isEqualTo(2);
      var attendance = "/workplace/v1/me/attendance";
      assertThat(data(send("GET", attendance, firstDesktop, null)).path("status").asText()).isEqualTo("IN_SHIFT");
      assertThat(data(send("GET", attendance, longAn, null)).path("status").asText()).isEqualTo("NOT_ENTERED");
      String exitQr = "/workplace/v1/stations/" + ENTRY + "-OUT/qr/EXIT";
      String duplicateEntry = data(send("POST", entryQr, admin, null)).path("code").asText();
      assertThat(data(send("POST", checkIn, firstDesktop, Map.of("code", duplicateEntry)))
          .path("reasonCode").asText()).isEqualTo("ANTI_PASSBACK");

      String exit = data(send("POST", exitQr, admin, null)).path("code").asText();
      String otherExit = data(send("POST", exitQr, admin, null)).path("code").asText();
      var exitRequests = List.of(
          HTTP.sendAsync(jsonRequest("POST", checkIn, firstPhone, Map.of("code", exit)), HttpResponse.BodyHandlers.ofString()),
          HTTP.sendAsync(jsonRequest("POST", checkIn, firstDesktop, Map.of("code", otherExit)), HttpResponse.BodyHandlers.ofString()));
      var exits = new java.util.ArrayList<JsonNode>();
      for (var call : exitRequests) exits.add(data(call.join()));
      assertThat(exits).extracting(result -> result.path("decision").asText()).containsExactlyInAnyOrder("ALLOW", "DENY");
      var out = exits.stream().filter(result -> "ALLOW".equals(result.path("decision").asText())).findFirst().orElseThrow();
      assertThat(out.path("direction").asText()).isEqualTo("EXIT");
      assertThat(out.path("command").asText()).isEqualTo("ACKED");
      String duplicateExit = data(send("POST", exitQr, admin, null)).path("code").asText();
      assertThat(data(send("POST", checkIn, firstDesktop, Map.of("code", duplicateExit)))
          .path("reasonCode").asText()).isEqualTo("ALREADY_EXITED");
      assertThat(data(send("POST", checkIn, firstDesktop, Map.of("code",
          data(send("POST", entryQr, admin, null)).path("code").asText()))).path("reasonCode").asText())
          .isEqualTo("SHIFT_COMPLETED");
      String finalExit = data(send("POST", exitQr, admin, null)).path("code").asText();
      assertThat(data(send("POST", checkIn, firstDesktop, Map.of("code", finalExit)))
          .path("reasonCode").asText()).isEqualTo("ALREADY_EXITED");
      for (int attempt = 0; attempt < 80 && accepted(jdbc) != 3; attempt++) Thread.sleep(100);
      assertThat(accepted(jdbc)).isEqualTo(3);
      var closed = data(send("GET", attendance, firstDesktop, null));
      assertThat(closed.path("status").asText()).isEqualTo("LEFT");
      assertThat(closed.path("lastEntry").asText()).isEqualTo(data(first).path("scannedAt").asText());
      assertThat(closed.path("lastExit").asText()).isEqualTo(out.path("scannedAt").asText());
      var closedQr = send("POST", "/workplace/v1/me/qr", firstDesktop, null);
      assertThat(closedQr.statusCode()).isEqualTo(409);
      assertThat(data(closedQr).path("code").asText()).isEqualTo("SHIFT_COMPLETED");

      for (String state : List.of("SENT", "UNKNOWN")) {
        jdbc.update("INSERT INTO access_attempt(event_id,site_id,employee_id,command_state) VALUES (?,?,?,?)",
            "pending-" + state, "SITE-BD", "NV202", state);
          String fresh = data(send("POST", entryQr, admin, null)).path("code").asText();
        assertThat(data(send("POST", checkIn, secondPhone, Map.of("code", fresh))).path("reasonCode").asText())
            .isEqualTo("COMMAND_PENDING");
        jdbc.update("DELETE FROM access_attempt WHERE event_id=?", "pending-" + state);
      }

      int issuedToday = jdbc.queryForObject("SELECT COUNT(*) FROM edge_audit WHERE actor='admin' AND action='STATION_QR_ISSUED'", Integer.class);
      for (int i = issuedToday; i < 30; i++) {
        assertThat(send("POST", entryQr, admin, null).statusCode()).isEqualTo(200);
      }
      var limited = send("POST", entryQr, admin, null);
      assertThat(limited.statusCode()).isEqualTo(429);
      assertThat(data(limited).path("code").asText()).isEqualTo("STATION_QR_RATE_LIMIT");
      assertThat(jdbc.queryForObject("""
          SELECT COUNT(*) FROM edge_audit WHERE actor='admin' AND action='STATION_QR_ISSUED'
          """, Integer.class)).isEqualTo(30);
    }
  }

  @Test
  void enforcesIdentityAndSiteScopeAndRecoversConcurrentPersonalScans() throws Exception {
    byte[] key = new byte[32];
    new SecureRandom().nextBytes(key);
    String database = "jdbc:h2:file:" + temporary.resolve("workplace").toAbsolutePath().toString().replace('\\', '/');
    try (var app = (ServletWebServerApplicationContext) new SpringApplicationBuilder(EdgeApplication.class)
        .run("--spring.profiles.active=workplace", "--server.port=0", "--spring.datasource.url=" + database,
            "--spring.datasource.username=sa", "--spring.datasource.password=",
            "--TMC_SESSION_KEY=" + Base64.getEncoder().encodeToString(key), "--TMC_ADMIN_PASSWORD=" + INITIAL,
            "--tmc.timesheet.export-dir=" + temporary.resolve("exports"))) {
      base = "http://127.0.0.1:" + app.getWebServer().getPort();
      json = app.getBean(ObjectMapper.class);
      var jdbc = app.getBean(JdbcTemplate.class);
      assertThat(send("GET", "/demo/v1/employees", null, null).statusCode()).isEqualTo(404);
      assertThat(send("POST", "/workplace/v1/me/qr", null, Map.of()).statusCode()).isEqualTo(401);
      var admin = activate("admin", "/workplace/v1/accounts");
      var stations = data(send("GET", "/admin/v1/stations", admin, null));
      assertThat(stations.path("siteIds").toString()).isEqualTo("[\"SITE-BD\",\"SITE-LA\"]");
      assertThat(stations.path("stations").toString()).contains("BD-G01", "BD-G01-OUT", "LA-G01", "LA-G01-OUT");
      create(admin, user("ngoc", "NV101", "Nguyễn Ngọc", "SITE-BD"));
      create(admin, user("linh", "NV102", "Phạm Linh", "SITE-LA"));
      create(admin, Map.of("username", "nhansu", "password", INITIAL, "role", "HR"));
      var employee = activate("ngoc", "/workplace/v1/me/employee");
      var coworker = activate("linh", "/workplace/v1/me/employee");
      var hr = activate("nhansu", "/attendance/v1/timesheets/employees");
      assertThat(data(send("GET", "/workplace/v1/me/employee", employee, null)).path("id").asText()).isEqualTo("NV101");
      assertThat(send("GET", "/auth/v1/me", employee.replace(";", "x;"), null).statusCode()).isEqualTo(401);
      assertThat(send("GET", "/workplace/v1/accounts", employee, null).statusCode()).isEqualTo(403);
      var period = YearMonth.from(app.getBean(tmc.attendance.application.TimesheetCalculator.class).workDate(Instant.now()));
      var month = "/attendance/v1/timesheets?month=" + period;
      assertThat(send("GET", month + "&employeeId=NV102", employee, null).statusCode()).isEqualTo(403);
      assertThat(send("GET", "/attendance/v1/timesheets/csv?month=" + period, employee, null).statusCode()).isEqualTo(403);
      assertThat(send("GET", "/attendance/v1/timesheets/xlsx?month=" + period, employee, null).statusCode()).isEqualTo(403);

      var otherLogin = HTTP.send(request("/auth/v1/login", null)
          .header("Content-Type", "application/json")
          .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Version/18.0 Mobile/15E148 Safari/604.1")
          .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("username", "ngoc", "password", PASSWORD))))
          .build(), HttpResponse.BodyHandlers.ofString());
      assertThat(otherLogin.statusCode()).isEqualTo(200);
      var otherSession = cookie(otherLogin);
      var exposedQr = personalPayload(employee);
      var activityPath = "/workplace/v1/me/activity";
      var activity = data(send("GET", activityPath, employee, null));
      assertThat(activity.path("otherSessions").asInt()).isEqualTo(1);
      assertThat(activity.path("recentLogins").get(0).path("deviceLabel").asText()).contains("iPhone");
      assertThat(data(send("POST", "/auth/v1/sessions/close-others", employee, null)).path("closed").asInt()).isEqualTo(1);
      assertThat(send("GET", activityPath, otherSession, null).statusCode()).isEqualTo(401);
      assertThat(send("GET", "/auth/v1/me", employee, null).statusCode()).isEqualTo(200);
      String personal = "/workplace/v1/me/check-in/personal";
      assertThat(data(send("POST", personal, employee, exposedQr)).path("code").asText()).isEqualTo("REVOKED");

      var first = personalPayload(employee);
      var second = personalPayload(coworker);
      assertThat(data(send("POST", personal, coworker, first)).path("code").asText()).isEqualTo("QR_OWNER_MISMATCH");
      var calls = List.of(sendPersonalAsync(personal, employee, first), sendPersonalAsync(personal, coworker, second),
          sendPersonalAsync(personal, employee, first));
      CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).join();
      for (var call : calls) assertThat(call.get().statusCode()).isIn(200, 409);
      var retry = data(send("POST", personal, employee, first));
      assertThat(retry.path("decision").asText()).isEqualTo("ALLOW");
      for (int attempt = 0; attempt < 80 && accepted(jdbc) != 2; attempt++) Thread.sleep(100);
      assertThat(accepted(jdbc)).isEqualTo(2);
      assertThat(data(send("GET", "/workplace/v1/me/attendance", employee, null)).path("status").asText()).isEqualTo("IN_SHIFT");
      var updatedActivity = data(send("GET", activityPath, employee, null));
      assertThat(updatedActivity.path("otherSessions").asInt()).isZero();
      assertThat(updatedActivity.path("recentLogins").get(0).path("active").asBoolean()).isFalse();
      assertThat(updatedActivity.path("scans").size()).isEqualTo(1);
      assertThat(updatedActivity.path("scans").get(0).path("eventId").asText()).isEqualTo(retry.path("eventId").asText());
      assertThat(updatedActivity.path("scans").get(0).path("siteId").asText()).isEqualTo("SITE-BD");
      assertThat(send("GET", month, employee, null).body()).contains("Nguyễn Ngọc").doesNotContain("Phạm Linh");
      assertThat(send("GET", month, hr, null).body()).contains("Nguyễn Ngọc", "Phạm Linh");
      assertThat(send("GET", month + "&siteId=SITE-LA", admin, null).body()).contains("Phạm Linh").doesNotContain("Nguyễn Ngọc");
      assertThat(send("GET", "/attendance/v1/timesheets/employees?siteId=SITE-BD", admin, null).body())
          .contains("NV101").doesNotContain("NV102");
      var query = "?month=" + period + "&siteId=SITE-LA";
      assertThat(send("GET", "/attendance/v1/timesheets/csv" + query, admin, null).body())
          .contains("Phạm Linh", "Long An").doesNotContain("Nguyễn Ngọc");
      var excel = HTTP.send(request("/attendance/v1/timesheets/xlsx" + query, admin).GET().build(),
          HttpResponse.BodyHandlers.ofByteArray());
      assertThat(excel.statusCode()).isEqualTo(200);
      try (var book = new XSSFWorkbook(new ByteArrayInputStream(excel.body()))) {
        var detail = book.getSheet("Chi tiết ngày");
        assertThat(detail.getLastRowNum()).isEqualTo(1);
        assertThat(detail.getRow(1).getCell(0).getStringCellValue()).isEqualTo("NV102");
        assertThat(detail.getRow(1).getCell(2).getStringCellValue()).isEqualTo("Long An");
      }
      assertThat(send("PATCH", "/workplace/v1/accounts/ngoc", admin, Map.of("enabled", false)).statusCode()).isEqualTo(200);
      assertThat(send("GET", "/auth/v1/me", employee, null).statusCode()).isEqualTo(401);
      assertThat(send("POST", personal, employee, first).statusCode()).isEqualTo(401);
    }
    try (var db = DriverManager.getConnection(database, "sa", ""); var statement = db.createStatement();
        var rows = statement.executeQuery("SELECT COUNT(*) FROM attendance_record WHERE eligible=TRUE")) {
      assertThat(rows.next()).isTrue();
      assertThat(rows.getInt(1)).isEqualTo(2);
    }
  }

  private static int accepted(JdbcTemplate jdbc) {
    return jdbc.queryForObject("SELECT COUNT(*) FROM attendance_record WHERE eligible=TRUE", Integer.class);
  }

  private Map<String, Object> user(String username, String employeeId, String name, String site) {
    return Map.of("username", username, "password", INITIAL, "role", "EMPLOYEE", "employeeId", employeeId,
        "fullName", name, "siteId", site, "departmentId", "SAN-XUAT", "accessGroup", "STAFF", "shiftId", "STANDARD");
  }

  private void create(String admin, Map<String, Object> request) throws Exception {
    var response = send("POST", "/workplace/v1/accounts", admin, request);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
  }

  private String activate(String user, String protectedUrl) throws Exception {
    var initial = login(user, INITIAL);
    assertThat(data(initial).path("changeRequired").asBoolean()).isTrue();
    assertThat(send("GET", protectedUrl, cookie(initial), null).statusCode()).isIn(401, 403);
    assertThat(send("POST", "/auth/v1/password", cookie(initial), Map.of("current", INITIAL, "replacement", PASSWORD))
        .statusCode()).isEqualTo(204);
    assertThat(send("GET", "/auth/v1/me", cookie(initial), null).statusCode()).isEqualTo(401);
    var active = send("POST", "/auth/v1/login", deviceCookie(cookie(initial)), Map.of("username", user, "password", PASSWORD));
    assertThat(active.statusCode()).as(active.body()).isEqualTo(200);
    assertThat(data(active).path("changeRequired").asBoolean()).isFalse();
    return cookie(active);
  }

  private HttpResponse<String> login(String user, String password) throws Exception {
    var reply = send("POST", "/auth/v1/login", null, Map.of("username", user, "password", password));
    assertThat(reply.statusCode()).as(reply.body()).isEqualTo(200);
    assertThat(reply.headers().firstValue("Set-Cookie").orElseThrow()).contains("HttpOnly", "Secure", "SameSite=Strict");
    return reply;
  }

  private String cookie(HttpResponse<String> response) {
    return response.headers().allValues("Set-Cookie").stream().map(value -> value.split(";", 2)[0])
        .collect(java.util.stream.Collectors.joining("; "));
  }

  private String deviceCookie(String cookies) {
    return java.util.Arrays.stream(cookies.split("; ")).filter(value -> value.startsWith("tmc_device="))
        .findFirst().orElseThrow();
  }

  private String browserReference(String session) throws Exception {
    var devices = data(send("GET", "/workplace/v1/me/devices", session, null)).path("devices");
    for (var device : devices) {
      if (device.path("current").asBoolean()) return device.path("reference").asText();
    }
    throw new AssertionError("Current browser missing");
  }

  private void approve(String actor, String browser, String devices) throws Exception {
    var reply = send("PATCH", devices + "/" + browserReference(browser), actor, Map.of("trusted", true));
    assertThat(reply.statusCode()).as(reply.body()).isEqualTo(204);
  }

  private Map<String, Object> personalPayload(String employee) throws Exception {
    var qr = send("POST", "/workplace/v1/me/qr", employee, null);
    assertThat(qr.statusCode()).as(qr.body()).isEqualTo(200);
    return Map.of("code", data(qr).path("token").asText());
  }

  private CompletableFuture<HttpResponse<String>> sendPersonalAsync(String path, String session, Map<String, Object> body) throws Exception {
    return HTTP.sendAsync(jsonRequest("POST", path, session, body), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> send(String method, String path, String session, Map<String, ?> payload) throws Exception {
    return HTTP.send(jsonRequest(method, path, session, payload), HttpResponse.BodyHandlers.ofString());
  }

  private HttpRequest jsonRequest(String method, String path, String session, Map<String, ?> payload) throws Exception {
    var request = request(path, session);
    var body = payload == null ? HttpRequest.BodyPublishers.noBody() :
        HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload));
    if (payload != null) request.header("Content-Type", "application/json");
    return request.method(method, body).build();
  }

  private HttpRequest.Builder request(String path, String session) {
    var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(10));
    return session == null ? request : request.header("Cookie", session);
  }

  private JsonNode data(HttpResponse<String> response) throws Exception { return json.readTree(response.body()); }
}
