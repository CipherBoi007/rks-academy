package in.rks.academy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.rks.academy.admin.AdminUser;
import in.rks.academy.admin.AdminUserRepository;
import in.rks.academy.online.CashfreeGateway;
import in.rks.academy.setup.OwnerSetupRunner;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.util.LinkedMultiValueMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Boots the real app against a throwaway local PostgreSQL database (see {@link TestDatabase}) with every
 * migration and the dev demo seed, pinned to 2026-11-05. Tests are ordered because later ones record payments
 * that change the totals the early ones assert.
 */
@ActiveProfiles("dev")
@Import(TestDatabase.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "APP_DEMO_DATE=2026-11-05")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ApiIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @Autowired AdminUserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired OwnerSetupRunner setup;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    /** Stands in for Cashfree: online payment is off (enabled() is false) until a test switches it on. */
    @MockitoBean CashfreeGateway cashfree;

    String owner;
    String coach;

    @BeforeAll
    void signIn() throws Exception {
        owner = login("9000000000", "123456").get("token").asText();
        coach = login("9000000001", "123456").get("token").asText();
    }

    @Test
    @Order(1)
    void dashboardMatchesTheDesignScreenshots() throws Exception {
        JsonNode s = get(owner, "/dashboard/summary");
        assertThat(s.get("activePlayers").asInt()).isEqualTo(30);
        assertThat(s.get("newThisMonth").asInt()).isEqualTo(3);
        assertThat(s.get("collectedThisMonth").decimalValue()).isEqualByComparingTo("66900");
        assertThat(s.get("paymentsThisMonth").asInt()).isEqualTo(12);
        assertThat(s.get("duePlayers").asInt()).isEqualTo(9);

        JsonNode fees = get(owner, "/payments/summary");
        assertThat(fees.get("upiPct").asInt()).isEqualTo(79);

        JsonNode recent = get(owner, "/payments?size=2").get("content");
        assertThat(recent.get(0).get("receiptNo").asText()).isEqualTo("RKS/26/1126");
        assertThat(recent.get(1).get("receiptNo").asText()).isEqualTo("RKS/26/1000");
    }

    @Test
    @Order(2)
    void playersFilterByFeeStatusAndSearch() throws Exception {
        JsonNode due = get(owner, "/players?feeStatus=DUE");
        assertThat(due.get("totalElements").asInt()).isEqualTo(9);
        JsonNode byCode = get(owner, "/players?q=RKS105").get("content");
        assertThat(byCode).hasSize(1);
        assertThat(byCode.get(0).get("name").asText()).isEqualTo("Karthik Raja");
        assertThat(get(owner, "/players?courtId=4").get("totalElements").asInt()).isEqualTo(8);
    }

    @Test
    @Order(2)
    void monthStartRemindersGoToUnpaidNewPeriodsOnce() throws Exception {
        // 9 players are due, but Meenakshi's quarterly period began in October, so 8 get a November reminder.
        JsonNode first = json.readTree(call(owner, HttpMethod.POST, "/notifications/fee-reminders", null).getBody());
        assertThat(first.get("eligible").asInt()).isEqualTo(8);
        assertThat(first.get("sent").asInt()).isEqualTo(8);

        JsonNode again = json.readTree(call(owner, HttpMethod.POST, "/notifications/fee-reminders", null).getBody());
        assertThat(again.get("sent").asInt()).isZero();
        assertThat(again.get("alreadySent").asInt()).isEqualTo(8);

        JsonNode log = get(owner, "/notifications/fee-reminders?month=2026-11");
        assertThat(log.get("totalElements").asInt()).isEqualTo(8);
        assertThat(log.get("content").get(0).get("toMobile").asText()).startsWith("91");

        // Tests use the log provider: recorded, but delivered to nobody, so all 8 need attention.
        JsonNode status = get(owner, "/notifications/fee-reminders/status?month=2026-11");
        assertThat(status.get("delivered").asInt()).isZero();
        assertThat(status.get("undelivered").asInt()).isEqualTo(8);
        assertThat(call(coach, HttpMethod.POST, "/notifications/fee-reminders", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(3)
    void coachesNeverSeeFeeAmounts() throws Exception {
        JsonNode s = get(coach, "/dashboard/summary");
        assertThat(s.get("collectedThisMonth").isNull()).isTrue();
        assertThat(s.get("pendingDues").isNull()).isTrue();
        assertThat(get(coach, "/fee-plans").get(0).get("price").isNull()).isTrue();
        assertThat(call(coach, HttpMethod.GET, "/dues", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(coach, HttpMethod.GET, "/players/1/payments", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(coach, HttpMethod.GET, "/fee-policy", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(coach, HttpMethod.POST, "/payments", Map.of("playerId", 3, "mode", "UPI"))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // Players still carry the PAID/DUE chip for coaches.
        assertThat(get(coach, "/players/3").get("feeStatus").asText()).isEqualTo("DUE");
    }

    @Test
    @Order(4)
    void unauthenticatedAndBadCredentialsAreRejected() throws Exception {
        assertThat(call(null, HttpMethod.GET, "/players", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ResponseEntity<String> bad = call(null, HttpMethod.POST, "/auth/login",
                Map.of("mobile", "9000000000", "pin", "9999"));
        assertThat(bad.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(json.readTree(bad.getBody()).get("code").asText()).isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    @Order(5)
    void recordingAPaymentClearsTheDueAndIssuesTheNextReceipt() throws Exception {
        JsonNode quote = json.readTree(call(owner, HttpMethod.POST, "/payments/quote",
                Map.of("playerId", 3)).getBody());
        assertThat(quote.get("periodFrom").asText()).isEqualTo("2026-11-01");
        assertThat(quote.get("total").decimalValue()).isEqualByComparingTo("1500");

        ResponseEntity<String> saved = call(owner, HttpMethod.POST, "/payments",
                Map.of("playerId", 3, "mode", "UPI"));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(json.readTree(saved.getBody()).get("receiptNo").asText()).isEqualTo("RKS/26/1197");

        assertThat(get(owner, "/players/3").get("feeStatus").asText()).isEqualTo("PAID");
        JsonNode receipt = get(owner, "/receipts/26/1197");
        assertThat(receipt.get("totalInWords").asText()).isEqualTo("Rupees One Thousand Five Hundred Only");
    }

    @Test
    @Order(6)
    void siblingDiscountAndLateFeeAreApplied() throws Exception {
        // Pranav (RKS107) is the 2nd sibling: 10% off. He's paid to December, so this quotes January.
        JsonNode pranav = json.readTree(call(owner, HttpMethod.POST, "/payments/quote",
                Map.of("playerId", 7)).getBody());
        assertThat(pranav.get("siblingRank").asInt()).isEqualTo(2);
        assertThat(pranav.get("total").decimalValue()).isEqualByComparingTo("3780");

        // Meenakshi's quarterly period began 1 Oct, so by 5 Nov the late fee is at its cap.
        JsonNode meenakshi = json.readTree(call(owner, HttpMethod.POST, "/payments/quote",
                Map.of("playerId", 10)).getBody());
        assertThat(meenakshi.get("lateFee").decimalValue()).isEqualByComparingTo("300");
    }

    @Test
    @Order(7)
    void overriddenAmountNeedsAReason() throws Exception {
        ResponseEntity<String> noReason = call(owner, HttpMethod.POST, "/payments",
                Map.of("playerId", 10, "mode", "CASH", "amount", 4200));
        assertThat(noReason.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<String> withReason = call(owner, HttpMethod.POST, "/payments",
                Map.of("playerId", 10, "mode", "CASH", "amount", 4200, "note", "Late fee waived"));
        JsonNode body = json.readTree(withReason.getBody());
        assertThat(body.get("adjustment").decimalValue()).isEqualByComparingTo("-300");
        assertThat(body.get("amount").decimalValue()).isEqualByComparingTo("4200");
    }

    @Test
    @Order(8)
    void attendanceSavesAndValidates() throws Exception {
        Map<String, Object> req = Map.of("date", "2026-11-05", "batchId", 1, "entries",
                java.util.List.of(Map.of("playerId", 1, "status", "PRESENT")));
        JsonNode sheet = json.readTree(call(coach, HttpMethod.POST, "/attendance", req).getBody());
        assertThat(sheet.get("present").asInt()).isEqualTo(1);
        assertThat(sheet.get("unmarked").asInt()).isEqualTo(3);

        Map<String, Object> future = Map.of("date", "2026-11-06", "batchId", 1, "entries",
                java.util.List.of(Map.of("playerId", 1, "status", "PRESENT")));
        assertThat(call(coach, HttpMethod.POST, "/attendance", future).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @Order(9)
    void storeAdsAndRelatedProducts() throws Exception {
        JsonNode related = json.readTree(call(owner, HttpMethod.GET, "/products/1/related", null).getBody());
        assertThat(related.get(0).get("name").asText()).isEqualTo("Windstorm 72");
        assertThat(get(owner, "/products/1").get("savings").decimalValue()).isEqualByComparingTo("2500");
    }

    @Test
    @Order(10)
    void forcedPinChangeLocksEverythingElse() throws Exception {
        AdminUser fresh = new AdminUser();
        fresh.setName("New Owner");
        fresh.setMobile("9111111111");
        fresh.setRole(AdminUser.Role.OWNER);
        fresh.setPinHash(encoder.encode("482913"));
        fresh.setMustChangePin(true);
        users.save(fresh);

        JsonNode first = login("9111111111", "482913");
        assertThat(first.get("mustChangePin").asBoolean()).isTrue();
        String temp = first.get("token").asText();

        ResponseEntity<String> blocked = call(temp, HttpMethod.GET, "/players", null);
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(json.readTree(blocked.getBody()).get("code").asText()).isEqualTo("PIN_CHANGE_REQUIRED");

        assertThat(call(temp, HttpMethod.POST, "/auth/change-pin",
                Map.of("currentPin", "482913", "newPin", "123456")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY); // weak
        assertThat(call(temp, HttpMethod.POST, "/auth/change-pin",
                Map.of("currentPin", "482913", "newPin", "73051")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST); // shorter than 6 digits
        assertThat(call(temp, HttpMethod.POST, "/auth/change-pin",
                Map.of("currentPin", "482913", "newPin", "7305190462813")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST); // longer than 12 digits

        JsonNode changed = json.readTree(call(temp, HttpMethod.POST, "/auth/change-pin",
                Map.of("currentPin", "482913", "newPin", "730519")).getBody());
        assertThat(changed.get("mustChangePin").asBoolean()).isFalse();
        assertThat(call(changed.get("token").asText(), HttpMethod.GET, "/players", null).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // A PIN set before the 6-digit minimum still signs in once, but must be replaced before anything else works.
        AdminUser legacy = new AdminUser();
        legacy.setName("Legacy Login");
        legacy.setMobile("9111111112");
        legacy.setRole(AdminUser.Role.OWNER);
        legacy.setPinHash(encoder.encode("4826"));
        users.save(legacy);
        JsonNode old = login("9111111112", "4826");
        assertThat(old.get("mustChangePin").asBoolean()).isTrue();
        assertThat(call(old.get("token").asText(), HttpMethod.GET, "/players", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(11)
    void ownerSetupIsOneTimeOnly() {
        // The dev seed already has an owner, so setup must refuse and change nothing.
        long before = users.count();
        assertThat(setup.setUp("Someone", "9222222222")).isEqualTo(1);
        assertThat(users.count()).isEqualTo(before);
    }

    @Test
    @Order(12)
    void apiNeverSaysStudent() {
        String spec = http.getForObject("/v3/api-docs", String.class);
        assertThat(spec).isNotBlank().doesNotContainIgnoringCase("student");
    }

    @Test
    @Order(13)
    void ownerCreatesACoachLoginThatMustChangeItsPin() throws Exception {
        ResponseEntity<String> created = call(owner, HttpMethod.POST, "/staff",
                Map.of("name", "K. Priya", "mobile", "9333333333", "role", "COACH", "coachId", 1));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getHeaders().getCacheControl()).contains("no-store");
        JsonNode body = json.readTree(created.getBody());
        String tempPin = body.get("temporaryPin").asText();
        long id = body.get("staff").get("id").asLong();
        assertThat(tempPin).matches("\\d{6}");

        assertThat(call(owner, HttpMethod.POST, "/staff",
                Map.of("name", "Dup", "mobile", "9333333333", "role", "COACH")).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        String first = login("9333333333", tempPin).get("token").asText();
        assertThat(call(first, HttpMethod.GET, "/players", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        String coachToken = json.readTree(call(first, HttpMethod.POST, "/auth/change-pin",
                Map.of("currentPin", tempPin, "newPin", "582039")).getBody()).get("token").asText();
        assertThat(call(coachToken, HttpMethod.GET, "/players", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(coachToken, HttpMethod.GET, "/dues", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // A PIN reset signs the coach out everywhere at once.
        call(owner, HttpMethod.POST, "/staff/" + id + "/reset-pin", null);
        assertThat(call(coachToken, HttpMethod.GET, "/players", null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        // Turning a login off works; turning off your own login is refused.
        call(owner, HttpMethod.PUT, "/staff/" + id, Map.of("name", "K. Priya", "role", "COACH", "active", false));
        assertThat(call(owner, HttpMethod.GET, "/staff", null).getBody()).contains("\"active\":false");
        long ownerId = get(owner, "/auth/me").get("id").asLong();
        ResponseEntity<String> self = call(owner, HttpMethod.PUT, "/staff/" + ownerId,
                Map.of("name", "R. Sethupathi", "role", "OWNER", "active", false));
        assertThat(json.readTree(self.getBody()).get("code").asText()).isEqualTo("CANNOT_CHANGE_SELF");
        assertThat(call(coach, HttpMethod.GET, "/staff", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(14)
    void aVoidedPaymentStopsCountingAndThePeriodCanBePaidAgain() throws Exception {
        JsonNode payment = get(owner, "/payments?playerId=3&size=1").get("content").get(0);
        long id = payment.get("id").asLong();
        long countBefore = get(owner, "/payments/summary").get("paymentCount").asLong();

        assertThat(call(owner, HttpMethod.POST, "/payments/" + id + "/void", Map.of("reason", ""))
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode voided = json.readTree(call(owner, HttpMethod.POST, "/payments/" + id + "/void",
                Map.of("reason", "Recorded against the wrong player")).getBody());
        assertThat(voided.get("voided").asBoolean()).isTrue();
        assertThat(call(owner, HttpMethod.POST, "/payments/" + id + "/void", Map.of("reason", "again"))
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        assertThat(get(owner, "/players/3").get("feeStatus").asText()).isEqualTo("DUE");
        assertThat(get(owner, "/payments/summary").get("paymentCount").asLong()).isEqualTo(countBefore - 1);
        String receiptPath = payment.get("receiptNo").asText().substring("RKS/".length());
        assertThat(get(owner, "/receipts/" + receiptPath).get("voided").asBoolean()).isTrue();

        assertThat(call(owner, HttpMethod.POST, "/payments", Map.of("playerId", 3, "mode", "UPI"))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(get(owner, "/players/3").get("feeStatus").asText()).isEqualTo("PAID");
    }

    @Test
    @Order(15)
    void courtsCoachesAndBatchesAreManagedSafely() throws Exception {
        JsonNode court = json.readTree(call(owner, HttpMethod.POST, "/courts",
                Map.of("name", "Court 5", "surfaceType", "Wooden synthetic", "active", true)).getBody());
        assertThat(call(owner, HttpMethod.POST, "/courts",
                Map.of("name", "court 5", "surfaceType", "x", "active", true)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        assertThat(court.get("activePlayers").asLong()).isZero();

        // Batches use every court, so two batches can run at the same time.
        assertThat(call(owner, HttpMethod.POST, "/batches", Map.of("name", "Early Birds", "coachId", 1,
                "startTime", "06:00", "endTime", "07:00", "days", List.of("MONDAY", "WEDNESDAY"), "active", true))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // A court that players train on can't be turned off until they move.
        ResponseEntity<String> busyCourt = call(owner, HttpMethod.PUT, "/courts/1",
                Map.of("name", "Court 1", "surfaceType", "Wooden synthetic", "active", false));
        assertThat(json.readTree(busyCourt.getBody()).get("code").asText()).isEqualTo("COURT_IN_USE");

        ResponseEntity<String> busyBatch = call(owner, HttpMethod.PUT, "/batches/1", Map.of("name", "Morning Beginners",
                "coachId", 1, "startTime", "06:00", "endTime", "07:00", "days", List.of("MONDAY"), "active", false));
        assertThat(json.readTree(busyBatch.getBody()).get("code").asText()).isEqualTo("BATCH_IN_USE");
        ResponseEntity<String> busyCoach = call(owner, HttpMethod.PUT, "/coaches/1",
                Map.of("name", "S. Divya", "title", "Junior Coach", "active", false));
        assertThat(json.readTree(busyCoach.getBody()).get("code").asText()).isEqualTo("COACH_IN_USE");
        assertThat(call(coach, HttpMethod.POST, "/courts", Map.of("name", "X", "surfaceType", "x", "active", true))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(16)
    void exportsAreOwnerOnlySafeCsv() {
        ResponseEntity<String> csv = call(owner, HttpMethod.GET, "/exports/payments.csv?from=2026-11-01&to=2026-11-30", null);
        assertThat(csv.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(csv.getHeaders().getContentType().toString()).startsWith("text/csv");
        assertThat(csv.getHeaders().getContentDisposition().getFilename())
                .isEqualTo("rks-payments-2026-11-01-to-2026-11-30.csv");
        assertThat(csv.getBody()).startsWith("﻿Receipt,Paid on,Player ID").contains("RKS/26/1126").contains(",VOID,");
        // Meenakshi paid earlier in this suite; Lakshana is still due.
        assertThat(call(owner, HttpMethod.GET, "/exports/dues.csv", null).getBody())
                .contains("Lakshana Venkatesh").doesNotContain("Meenakshi Sundar");
        // A header row plus the 30 seeded players.
        assertThat(call(owner, HttpMethod.GET, "/exports/players.csv", null).getBody().lines().count()).isEqualTo(31);
        assertThat(call(owner, HttpMethod.GET, "/exports/attendance.csv?from=2026-11-02&to=2026-11-05", null).getBody())
                .contains("Morning Intermediate");
        assertThat(call(owner, HttpMethod.GET, "/exports/payments.csv?from=2025-01-01&to=2026-11-30", null)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(coach, HttpMethod.GET, "/exports/players.csv", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(17)
    void shopEditorUploadsPhotosAndArchivesProducts() throws Exception {
        String url = json.readTree(upload(owner, "/products/images", PNG).getBody()).get("url").asText();
        assertThat(url).startsWith("/api/v1/files/products/product-");
        assertThat(call(owner, HttpMethod.GET, url.substring("/api/v1".length()), null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(upload(owner, "/products/images", "not an image at all".getBytes()).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        Map<String, Object> product = new HashMap<>(Map.of("brand", "RKS", "category", "BAGS",
                "name", "Kit Bag", "price", 999, "mrp", 1299, "reviewCount", 0, "images", List.of(url),
                "specs", List.of(Map.of("label", "Capacity", "value", "2 rackets")),
                "variants", List.of(), "advertised", false));
        long id = json.readTree(call(owner, HttpMethod.POST, "/products", product).getBody()).get("id").asLong();

        product.put("images", List.of("https://evil.example/x.png"));
        ResponseEntity<String> linked = call(owner, HttpMethod.POST, "/products", product);
        assertThat(linked.getStatusCode()).as(linked.getBody()).isEqualTo(HttpStatus.BAD_REQUEST);

        call(owner, HttpMethod.DELETE, "/products/" + id, null);
        assertThat(get(owner, "/products?q=Kit Bag").get("totalElements").asInt()).isZero();
        assertThat(get(owner, "/products?q=Kit Bag&includeInactive=true").get("totalElements").asInt()).isEqualTo(1);
        assertThat(get(coach, "/products?q=Kit Bag&includeInactive=true").get("totalElements").asInt()).isZero();
        call(owner, HttpMethod.POST, "/products/" + id + "/restore", null);
        assertThat(get(owner, "/products?q=Kit Bag").get("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    @Order(18)
    void whatsAppSetupCanBeChecked() throws Exception {
        JsonNode status = get(owner, "/notifications/whatsapp");
        assertThat(status.get("provider").asText()).isEqualTo("log");
        assertThat(status.get("live").asBoolean()).isFalse();
        JsonNode test = json.readTree(call(owner, HttpMethod.POST, "/notifications/whatsapp/test",
                Map.of("mobile", "9000000000")).getBody());
        assertThat(test.get("ok").asBoolean()).isTrue();
        assertThat(test.get("preview").asText()).startsWith("Vanakkam Parent!");
    }

    // ---- Family portal ----------------------------------------------------------------------------------------

    @Test
    @Order(20)
    void parentsSignInWithTheirMobileNumberAndPin() throws Exception {
        JsonNode session = json.readTree(call(null, HttpMethod.POST, "/family/auth/login",
                Map.of("mobile", "9000000101", "pin", "123456")).getBody());
        assertThat(session.get("mustChangePin").asBoolean()).isFalse();
        String token = session.get("token").asText();

        // A wrong PIN and an unknown number get the same answer, so the form can't reveal who is a member.
        ResponseEntity<String> wrong = call(null, HttpMethod.POST, "/family/auth/login",
                Map.of("mobile", "9000000101", "pin", "654987"));
        ResponseEntity<String> unknown = call(null, HttpMethod.POST, "/family/auth/login",
                Map.of("mobile", "9999999999", "pin", "123456"));
        assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(json.readTree(unknown.getBody()).get("message").asText())
                .isEqualTo(json.readTree(wrong.getBody()).get("message").asText());

        JsonNode me = get(token, "/family/me");
        assertThat(me.get("holderName").asText()).isEqualTo("K. Murugan");
        assertThat(me.get("children")).hasSize(1);
        assertThat(me.get("children").get(0).get("code").asText()).isEqualTo("RKS101");

        // The two kinds of session never reach each other's endpoints.
        assertThat(call(token, HttpMethod.GET, "/players", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(token, HttpMethod.GET, "/dues", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(owner, HttpMethod.GET, "/family/me", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(21)
    void parentsSeeOnlyTheirOwnChildren() throws Exception {
        String token = familyLogin("9000020001"); // Preethi (RKS122) and Pranav (RKS107) share this parent
        JsonNode children = get(token, "/family/me").get("children");
        assertThat(children).extracting(c -> c.get("code").asText()).containsExactly("RKS122", "RKS107");

        long preethi = children.get(0).get("id").asLong();
        long pranav = children.get(1).get("id").asLong();
        assertThat(get(token, "/family/children/" + preethi).get("name").asText()).isEqualTo("Preethi Jayakumar");
        assertThat(get(token, "/family/children/" + preethi + "/payments")).isNotEmpty();
        assertThat(call(token, HttpMethod.GET, "/family/children/" + pranav + "/due", null).getStatusCode())
                .as("Pranav is paid to December").isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(get(token, "/family/receipts/26/1147").get("playerName").asText()).isEqualTo("Preethi Jayakumar");

        // The attendance calendar asks for one month at a time.
        JsonNode october = get(token, "/family/children/" + preethi + "/attendance?month=2026-10");
        assertThat(october.get("from").asText()).isEqualTo("2026-10-01");
        assertThat(october.get("days")).isNotEmpty()
                .allSatisfy(d -> assertThat(d.get("date").asText()).startsWith("2026-10"));
        assertThat(october.get("to").asText()).isEqualTo("2026-10-31");
        assertThat(call(token, HttpMethod.GET, "/family/children/2/attendance?month=2026-10", null)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Someone else's child or receipt simply doesn't exist for this parent.
        assertThat(call(token, HttpMethod.GET, "/family/children/2", null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(token, HttpMethod.GET, "/family/children/2/payments", null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(token, HttpMethod.GET, "/family/receipts/26/1126", null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        // The shop and its offers live in the family portal.
        assertThat(get(token, "/family/shop/ads?placement=HERO").get("name").asText()).isEqualTo("Astrox 77 Pro");
        assertThat(get(token, "/family/shop/products").get("totalElements").asInt()).isPositive();
        assertThat(call(owner, HttpMethod.GET, "/products/ads?placement=HERO", null).getStatusCode().is2xxSuccessful())
                .as("there is no ad endpoint in the staff API").isFalse();
    }

    @Test
    @Order(22)
    void theOwnerIssuesAOneTimePinThatMustBeReplaced() throws Exception {
        String before = familyLogin("9000000101");
        JsonNode status = get(owner, "/players/1/family-login");
        assertThat(status.get("mobile").asText()).isEqualTo("9000000101");
        assertThat(status.get("hasPin").asBoolean()).isTrue();
        assertThat(call(coach, HttpMethod.POST, "/players/1/family-login/pin", null).getStatusCode())
                .as("only the owner issues parent PINs").isEqualTo(HttpStatus.FORBIDDEN);

        JsonNode issued = json.readTree(call(owner, HttpMethod.POST, "/players/1/family-login/pin", null).getBody());
        String oneTime = issued.get("temporaryPin").asText();
        assertThat(oneTime).matches("\\d{6}");
        assertThat(issued.get("login").get("mustChangePin").asBoolean()).isTrue();

        // The new PIN replaces the old one and signs the parent out everywhere.
        assertThat(call(before, HttpMethod.GET, "/family/me", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(null, HttpMethod.POST, "/family/auth/login", Map.of("mobile", "9000000101", "pin", "123456"))
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // The one-time PIN opens nothing until the parent chooses their own.
        JsonNode first = json.readTree(call(null, HttpMethod.POST, "/family/auth/login",
                Map.of("mobile", "9000000101", "pin", oneTime)).getBody());
        assertThat(first.get("mustChangePin").asBoolean()).isTrue();
        assertThat(first.get("token").isNull()).isTrue();
        assertThat(call(null, HttpMethod.POST, "/family/auth/set-pin",
                Map.of("mobile", "9000000101", "currentPin", oneTime, "newPin", "111111")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        String token = json.readTree(call(null, HttpMethod.POST, "/family/auth/set-pin",
                Map.of("mobile", "9000000101", "currentPin", oneTime, "newPin", "583920")).getBody())
                .get("token").asText();
        assertThat(call(token, HttpMethod.GET, "/family/me", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(owner, "/players/1/family-login").get("mustChangePin").asBoolean()).isFalse();
        assertThat(call(null, HttpMethod.POST, "/family/auth/login", Map.of("mobile", "9000000101", "pin", "583920"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @Order(22)
    void fiveWrongPinsLockTheNumberForAWhile() throws Exception {
        for (int i = 0; i < 5; i++) {
            call(null, HttpMethod.POST, "/family/auth/login", Map.of("mobile", "9000020002", "pin", "654987"));
        }
        assertThat(call(null, HttpMethod.POST, "/family/auth/login", Map.of("mobile", "9000020002", "pin", "123456"))
                .getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    @Order(23)
    void accessEndsWhenTheChildLeavesTheAcademy() throws Exception {
        String token = familyLogin("9000000105"); // Karthik Raja's parent
        assertThat(call(token, HttpMethod.GET, "/family/me", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        call(owner, HttpMethod.POST, "/players/5/leave", null);
        assertThat(call(token, HttpMethod.GET, "/family/me", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @Order(24)
    void parentsReportUpiPaymentsAndTheOwnerConfirmsOrRejectsThem() throws Exception {
        // Two families with fees due, each with a single child, so their reports can't touch each other.
        List<long[]> due = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (JsonNode d : get(owner, "/dues?size=100").get("content")) {
            long id = d.get("player").get("id").asLong();
            String mobile = get(owner, "/players/" + id).get("contact").get("mobile").asText();
            if (seen.add(mobile) && get(owner, "/players/" + id).get("siblings").isEmpty()) {
                due.add(new long[] {id, Long.parseLong(mobile)});
            }
        }
        assertThat(due).hasSizeGreaterThanOrEqualTo(2);
        long playerId = due.get(0)[0];
        String token = familyLogin(String.valueOf(due.get(0)[1]));

        JsonNode fees = get(token, "/family/fees");
        assertThat(fees.get("totalDue").decimalValue()).isPositive();
        assertThat(fees.get("toReport").decimalValue()).isEqualByComparingTo(fees.get("totalDue").decimalValue());
        assertThat(fees.get("children").get(0).get("due").get("total").decimalValue()).isPositive();
        String amount = fees.get("toReport").decimalValue().toPlainString();

        // Bad references and dates are refused with a clear message.
        assertThat(call(token, HttpMethod.POST, "/family/payment-reports",
                Map.of("utr", "12345", "amount", amount, "paidOn", "2026-11-05")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(token, HttpMethod.POST, "/family/payment-reports",
                Map.of("utr", "431234567890", "amount", amount, "paidOn", "2026-11-06")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // The family app sends no amount: the report takes the fees due on the day of payment.
        ResponseEntity<String> sent = call(token, HttpMethod.POST, "/family/payment-reports",
                Map.of("utr", "4312 3456-7890", "paidOn", "2026-11-05"));
        assertThat(sent.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode report = json.readTree(sent.getBody());
        assertThat(report.get("utr").asText()).as("parents only see the last 4").isEqualTo("7890");
        assertThat(report.get("status").asText()).isEqualTo("PENDING");
        assertThat(report.get("amount").decimalValue()).isEqualByComparingTo(amount);
        assertThat(get(token, "/family/fees").get("toReport").decimalValue()).isZero();
        assertThat(call(token, HttpMethod.POST, "/family/payment-reports",
                Map.of("utr", "431234567891", "amount", amount, "paidOn", "2026-11-05")).getStatusCode())
                .as("nothing left to report").isEqualTo(HttpStatus.CONFLICT);

        // The owner sees the full reference; coaches see nothing.
        assertThat(call(coach, HttpMethod.GET, "/payment-reports", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        long id = report.get("id").asLong();
        JsonNode listed = get(owner, "/payment-reports").get(0);
        assertThat(listed.get("utr").asText()).isEqualTo("431234567890");
        assertThat(listed.get("status").asText()).isEqualTo("PENDING");

        // Rejected: the parent sees why and can report the same reference again.
        assertThat(call(owner, HttpMethod.POST, "/payment-reports/" + id + "/reject",
                Map.of("reason", "Not in the bank statement")).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode afterReject = get(token, "/family/fees");
        assertThat(afterReject.get("reports").get(0).get("rejectReason").asText()).isEqualTo("Not in the bank statement");
        assertThat(afterReject.get("toReport").decimalValue()).isPositive();
        long again = json.readTree(call(token, HttpMethod.POST, "/family/payment-reports",
                Map.of("utr", "431234567890", "amount", amount, "paidOn", "2026-11-05")).getBody()).get("id").asLong();

        // Confirmed: a UPI receipt is recorded and the fee is paid. Deciding twice is refused.
        JsonNode confirmed = json.readTree(call(owner, HttpMethod.POST, "/payment-reports/" + again + "/confirm",
                null).getBody());
        assertThat(confirmed.get("status").asText()).isEqualTo("CONFIRMED");
        String receiptNo = confirmed.get("items").get(0).get("receiptNo").asText();
        assertThat(receiptNo).startsWith("RKS/26/");
        assertThat(get(owner, "/players/" + playerId).get("feeStatus").asText()).isEqualTo("PAID");
        JsonNode paid = get(token, "/family/fees");
        assertThat(paid.get("totalDue").decimalValue()).isZero();
        assertThat(paid.get("payments").get(0).get("receiptNo").asText()).isEqualTo(receiptNo);
        assertThat(paid.get("payments").get(0).get("mode").asText()).isEqualTo("UPI");
        assertThat(call(owner, HttpMethod.POST, "/payment-reports/" + again + "/confirm", null).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(token, HttpMethod.POST, "/family/payment-reports", Map.of("utr", "431234567890", "amount", amount, "paidOn", "2026-11-05"))
                .getStatusCode()).as("a confirmed reference can't be used again").isEqualTo(HttpStatus.CONFLICT);

        // Fees collected at the desk meanwhile: confirming would record them twice, so it's refused.
        long other = due.get(1)[0];
        String otherToken = familyLogin(String.valueOf(due.get(1)[1]));
        String otherAmount = get(otherToken, "/family/fees").get("toReport").decimalValue().toPlainString();
        long pending = json.readTree(call(otherToken, HttpMethod.POST, "/family/payment-reports",
                Map.of("utr", "555566667777", "amount", otherAmount, "paidOn", "2026-11-05")).getBody()).get("id").asLong();
        assertThat(call(owner, HttpMethod.POST, "/payments", Map.of("playerId", other, "mode", "CASH"))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        ResponseEntity<String> refused = call(owner, HttpMethod.POST, "/payment-reports/" + pending + "/confirm", null);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json.readTree(refused.getBody()).get("code").asText()).isEqualTo("ALREADY_COLLECTED");
    }

    @Test
    @Order(25)
    void adultPlayersManageTheirOwnAccount() throws Exception {
        Map<String, Object> adult = new HashMap<>(Map.of("name", "Ravi Shankar", "dob", "1990-04-12",
                "gender", "MALE", "contactRelation", "SELF", "contactMobile", "9000099001", "level", "BEGINNER",
                "batchId", 1, "courtId", 1, "feePlanId", 1));
        adult.put("contactName", "Someone Else");

        // Under 18, a player needs a parent or guardian.
        Map<String, Object> minor = new HashMap<>(adult);
        minor.put("dob", "2012-01-01");
        ResponseEntity<String> refused = call(owner, HttpMethod.POST, "/players", minor);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json.readTree(refused.getBody()).get("code").asText()).isEqualTo("MINOR_NEEDS_GUARDIAN");
        minor.put("contactRelation", "GUARDIAN");
        minor.remove("contactName");
        assertThat(json.readTree(call(owner, HttpMethod.POST, "/players", minor).getBody()).get("code").asText())
                .isEqualTo("CONTACT_NAME_REQUIRED");

        // An adult is their own contact: the name is always theirs, whatever was sent.
        JsonNode created = json.readTree(call(owner, HttpMethod.POST, "/players", adult).getBody());
        long id = created.get("id").asLong();
        assertThat(created.get("contact").get("relation").asText()).isEqualTo("SELF");
        assertThat(created.get("contact").get("name").asText()).isEqualTo("Ravi Shankar");

        // They sign in to the family app with their own number and see themselves.
        String pin = json.readTree(call(owner, HttpMethod.POST, "/players/" + id + "/family-login/pin", null)
                .getBody()).get("temporaryPin").asText();
        String token = json.readTree(call(null, HttpMethod.POST, "/family/auth/set-pin",
                Map.of("mobile", "9000099001", "currentPin", pin, "newPin", "580317")).getBody()).get("token").asText();
        JsonNode me = get(token, "/family/me");
        assertThat(me.get("holderName").asText()).isEqualTo("Ravi Shankar");
        assertThat(me.get("children")).hasSize(1);
        assertThat(me.get("children").get(0).get("self").asBoolean()).isTrue();
    }

    @Test
    @Order(26)
    void playersWhoLeaveKeepTheirHistoryAndOnlyMistakesCanBeDeleted() throws Exception {
        // Player 3 has payments, so they can't be deleted, only marked as left.
        assertThat(get(owner, "/players/3").get("deletable").asBoolean()).isFalse();
        ResponseEntity<String> refused = call(owner, HttpMethod.DELETE, "/players/3", null);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json.readTree(refused.getBody()).get("code").asText()).isEqualTo("PLAYER_HAS_HISTORY");
        assertThat(call(coach, HttpMethod.POST, "/players/3/leave", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        JsonNode left = json.readTree(call(owner, HttpMethod.POST, "/players/3/leave", null).getBody());
        assertThat(left.get("active").asBoolean()).isFalse();
        assertThat(left.get("feeStatus").asText()).isEqualTo("LEFT");
        assertThat(get(owner, "/players?q=RKS103").get("totalElements").asInt()).isZero();
        assertThat(get(owner, "/players?q=RKS103&active=false").get("content").get(0).get("feeStatus").asText())
                .isEqualTo("LEFT");
        assertThat(get(owner, "/players/3/payments")).as("receipts are kept").isNotEmpty();
        assertThat(call(owner, HttpMethod.POST, "/players/3/leave", null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        JsonNode back = json.readTree(call(owner, HttpMethod.POST, "/players/3/rejoin", null).getBody());
        assertThat(back.get("active").asBoolean()).isTrue();
        assertThat(back.get("code").asText()).isEqualTo("RKS103");

        // A player added by mistake, with nothing on record, can be deleted outright.
        Map<String, Object> mistake = new HashMap<>(Map.of("name", "Typo Player", "dob", "2015-06-01",
                "gender", "FEMALE", "contactRelation", "PARENT", "contactName", "Someone",
                "contactMobile", "9000099003", "level", "BEGINNER", "batchId", 1, "courtId", 1, "feePlanId", 1));
        JsonNode created = json.readTree(call(owner, HttpMethod.POST, "/players", mistake).getBody());
        long id = created.get("id").asLong();
        assertThat(created.get("deletable").asBoolean()).isTrue();
        assertThat(call(owner, HttpMethod.DELETE, "/players/" + id, null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(owner, HttpMethod.GET, "/players/" + id, null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @Order(27)
    void membersPayTheMembershipFeeOnceOnItsOwnReceipt() throws Exception {
        // A members-only plan, and a ₹3,000 membership fee from the fee rules (effective next month in the app;
        // set directly here so it applies today).
        long memberPlan = json.readTree(call(owner, HttpMethod.POST, "/fee-plans", Map.of("name", "Member Monthly",
                "levelLabel", "Members", "price", 1200, "periodMonths", 1, "sessionsPerWeek", 6,
                "perks", List.of(), "mostPopular", false, "membersOnly", true)).getBody()).get("id").asLong();
        jdbc.update("UPDATE fee_policy SET membership_fee = 3000, registration_fee = 0"); // as at RKS

        Map<String, Object> adult = new HashMap<>(Map.of("name", "Meena Raj", "dob", "1988-02-02",
                "gender", "FEMALE", "contactRelation", "SELF", "contactMobile", "9000099010", "level", "BEGINNER",
                "batchId", 1, "courtId", 2, "feePlanId", memberPlan));

        // Members are adults, and the owner must say whether the fee is already paid.
        Map<String, Object> child = new HashMap<>(adult);
        child.putAll(Map.of("dob", "2014-02-02", "contactRelation", "PARENT", "contactName", "R. Raj",
                "membershipPaid", false));
        assertThat(json.readTree(call(owner, HttpMethod.POST, "/players", child).getBody()).get("code").asText())
                .isEqualTo("MEMBERS_ARE_ADULTS");
        assertThat(json.readTree(call(owner, HttpMethod.POST, "/players", adult).getBody()).get("code").asText())
                .isEqualTo("MEMBERSHIP_FEE_STATUS");

        // An existing member: already paid, never charged, nothing in the accounts.
        Map<String, Object> existing = new HashMap<>(adult);
        existing.putAll(Map.of("name", "Old Member", "contactMobile", "9000099011", "membershipPaid", true));
        JsonNode old = json.readTree(call(owner, HttpMethod.POST, "/players", existing).getBody());
        assertThat(old.get("membership").asText()).isEqualTo("PAID");
        assertThat(old.get("court").get("id").asLong()).isEqualTo(2);

        // A new member: the fee is due on its own, beside the month's fee.
        adult.put("membershipPaid", false);
        JsonNode meena = json.readTree(call(owner, HttpMethod.POST, "/players", adult).getBody());
        long id = meena.get("id").asLong();
        assertThat(meena.get("membership").asText()).isEqualTo("DUE");
        assertThat(meena.get("feeStatus").asText()).isEqualTo("DUE");
        JsonNode dues = get(owner, "/dues?size=100").get("content");
        assertThat(dues).filteredOn(d -> d.get("player").get("id").asLong() == id)
                .extracting(d -> d.get("kind").asText()).containsExactlyInAnyOrder("FEE", "MEMBERSHIP");

        // Collected on its own receipt; the month stays due until paid.
        JsonNode receipt = json.readTree(call(owner, HttpMethod.POST, "/payments",
                Map.of("playerId", id, "kind", "MEMBERSHIP", "mode", "CASH")).getBody());
        assertThat(receipt.get("kind").asText()).isEqualTo("MEMBERSHIP");
        assertThat(receipt.get("amount").decimalValue()).isEqualByComparingTo("3000");
        assertThat(receipt.get("periodFrom").isNull()).isTrue();
        assertThat(get(owner, "/receipts/" + receipt.get("receiptNo").asText().substring(4)).get("lines").get(0)
                .get("label").asText()).isEqualTo("Lifetime membership fee");
        assertThat(call(owner, HttpMethod.POST, "/payments", Map.of("playerId", id, "kind", "MEMBERSHIP", "mode", "CASH"))
                .getStatusCode()).as("only once").isEqualTo(HttpStatus.CONFLICT);
        JsonNode month = json.readTree(call(owner, HttpMethod.POST, "/payments",
                Map.of("playerId", id, "mode", "UPI")).getBody());
        assertThat(month.get("amount").decimalValue()).isEqualByComparingTo("1200");
        assertThat(get(owner, "/players/" + id).get("feeStatus").asText()).isEqualTo("PAID");

        // Membership is for life: moving to a regular plan and back charges nothing more.
        adult.put("feePlanId", 1);
        call(owner, HttpMethod.PUT, "/players/" + id, adult);
        adult.put("feePlanId", memberPlan);
        assertThat(json.readTree(call(owner, HttpMethod.PUT, "/players/" + id, adult).getBody())
                .get("membership").asText()).isEqualTo("PAID");
    }

    @Test
    @Order(28)
    void onlinePaymentsAreRecordedOnlyAfterCashfreeConfirmsThem() throws Exception {
        when(cashfree.enabled()).thenReturn(true);
        when(cashfree.mode()).thenReturn("sandbox");
        when(cashfree.createOrder(any())).thenReturn(new CashfreeGateway.CreatedOrder("cf_1", "session_abc"));

        // A family with a fee due and nothing reported by UPI.
        long playerId = 0;
        String mobile = null;
        for (JsonNode d : get(owner, "/dues?size=100").get("content")) {
            JsonNode p = get(owner, "/players/" + d.get("player").get("id").asLong());
            if ("FEE".equals(d.get("kind").asText()) && p.get("siblings").isEmpty()
                    && p.get("contact").get("mobile").asText().startsWith("90000001")) {
                playerId = p.get("id").asLong();
                mobile = p.get("contact").get("mobile").asText();
                break;
            }
        }
        assertThat(mobile).as("a family with a fee due").isNotNull();
        String token = familyLogin(mobile);
        JsonNode fees = get(token, "/family/fees");
        assertThat(fees.get("payTo").get("online").asBoolean()).isTrue();
        java.math.BigDecimal due = fees.get("toReport").decimalValue();

        // The server prices the order; a second Pay reuses it rather than opening another.
        JsonNode checkout = json.readTree(call(token, HttpMethod.POST, "/family/online-payments", null).getBody());
        String orderId = checkout.get("orderId").asText();
        assertThat(checkout.get("paymentSessionId").asText()).isEqualTo("session_abc");
        var sent = org.mockito.ArgumentCaptor.forClass(CashfreeGateway.NewOrder.class);
        verify(cashfree).createOrder(sent.capture());
        assertThat(sent.getValue().amount()).isEqualByComparingTo(due);
        assertThat(sent.getValue().customerPhone()).isEqualTo(mobile);
        assertThat(sent.getValue().returnUrl()).endsWith("/family/fees?order=" + orderId);
        assertThat(sent.getValue().notifyUrl()).endsWith("/api/webhooks/cashfree");
        assertThat(json.readTree(call(token, HttpMethod.POST, "/family/online-payments", null).getBody())
                .get("orderId").asText()).isEqualTo(orderId);
        verify(cashfree, times(1)).createOrder(any());

        // Still waiting at Cashfree: nothing is recorded.
        when(cashfree.fetchOrder(orderId)).thenReturn(new CashfreeGateway.RemoteOrder("ACTIVE", due, null));
        assertThat(get(token, "/family/online-payments/" + orderId).get("status").asText()).isEqualTo("ACTIVE");

        // A webhook without Cashfree's signature is refused.
        String body = "{\"type\":\"PAYMENT_SUCCESS_WEBHOOK\",\"data\":{\"order\":{\"order_id\":\"" + orderId + "\"}}}";
        when(cashfree.verifyWebhook(any(), any(), any())).thenReturn(false);
        assertThat(webhook(body).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Signed, and Cashfree confirms the exact amount: recorded as an online payment, once.
        when(cashfree.verifyWebhook(any(), any(), any())).thenReturn(true);
        when(cashfree.fetchOrder(orderId)).thenReturn(new CashfreeGateway.RemoteOrder("PAID", due,
                new CashfreeGateway.RemotePayment("cf_pay_1", due, "upi", java.time.OffsetDateTime.now())));
        assertThat(webhook(body).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(webhook(body).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode paid = get(token, "/family/online-payments/" + orderId);
        assertThat(paid.get("status").asText()).isEqualTo("PAID");
        assertThat(paid.get("items").get(0).get("receiptNo").asText()).startsWith("RKS/");
        assertThat(get(owner, "/players/" + playerId).get("feeStatus").asText()).isEqualTo("PAID");
        JsonNode history = get(owner, "/players/" + playerId + "/payments");
        assertThat(history).filteredOn(p -> "ONLINE".equals(p.get("mode").asText())).hasSize(1);
        assertThat(call(token, HttpMethod.POST, "/family/online-payments", null).getStatusCode())
                .as("nothing left to pay").isEqualTo(HttpStatus.CONFLICT);

        // Paid for the wrong amount: flagged for the owner, nothing recorded.
        String other = null;
        for (JsonNode d : get(owner, "/dues?size=100").get("content")) {
            JsonNode p = get(owner, "/players/" + d.get("player").get("id").asLong());
            if ("FEE".equals(d.get("kind").asText()) && p.get("siblings").isEmpty()
                    && !p.get("contact").get("mobile").asText().equals(mobile)) {
                other = p.get("contact").get("mobile").asText();
                break;
            }
        }
        assertThat(other).isNotNull();
        String otherToken = familyLogin(other);
        String otherOrder = json.readTree(call(otherToken, HttpMethod.POST, "/family/online-payments", null).getBody())
                .get("orderId").asText();
        when(cashfree.fetchOrder(otherOrder)).thenReturn(new CashfreeGateway.RemoteOrder("PAID", new java.math.BigDecimal("1"),
                new CashfreeGateway.RemotePayment("cf_pay_2", new java.math.BigDecimal("1"), "upi", java.time.OffsetDateTime.now())));
        webhook("{\"data\":{\"order\":{\"order_id\":\"" + otherOrder + "\"}}}");
        assertThat(get(otherToken, "/family/online-payments/" + otherOrder).get("status").asText()).isEqualTo("NEEDS_REVIEW");
        JsonNode review = get(owner, "/online-payments").get(0);
        assertThat(review.get("status").asText()).isEqualTo("NEEDS_REVIEW");
        assertThat(review.get("note").asText()).contains("nothing was recorded");
        assertThat(call(coach, HttpMethod.GET, "/online-payments", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // The owner refunds it in Cashfree and marks it sorted: once only, and never a paid order.
        assertThat(call(coach, HttpMethod.POST, "/online-payments/" + otherOrder + "/resolve", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(json.readTree(call(owner, HttpMethod.POST, "/online-payments/" + otherOrder + "/resolve", null).getBody())
                .get("status").asText()).isEqualTo("RESOLVED");
        assertThat(call(owner, HttpMethod.POST, "/online-payments/" + otherOrder + "/resolve", null).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(owner, HttpMethod.POST, "/online-payments/" + orderId + "/resolve", null).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    ResponseEntity<String> webhook(String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("x-webhook-timestamp", "1700000000000");
        headers.set("x-webhook-signature", "sig");
        return http.exchange("/api/v1/webhooks/cashfree", HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    /** Demo parents all have PIN 123456 (db/demo/V7_1). */
    String familyLogin(String mobile) throws Exception {
        return json.readTree(call(null, HttpMethod.POST, "/family/auth/login",
                Map.of("mobile", mobile, "pin", "123456")).getBody()).get("token").asText();
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    /** A valid 1x1 PNG. */
    static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");

    ResponseEntity<String> upload(String token, String path, byte[] bytes) {
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(MediaType.IMAGE_PNG);
        ByteArrayResource file = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return "photo.png";
            }
        };
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new HttpEntity<>(file, partHeaders));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(token);
        return http.exchange("/api/v1" + path, HttpMethod.POST, new HttpEntity<>(form, headers), String.class);
    }

    JsonNode login(String mobile, String pin) throws Exception {
        ResponseEntity<String> res = call(null, HttpMethod.POST, "/auth/login", Map.of("mobile", mobile, "pin", pin));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return json.readTree(res.getBody());
    }

    JsonNode get(String token, String path) throws Exception {
        ResponseEntity<String> res = call(token, HttpMethod.GET, path, null);
        assertThat(res.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
        return json.readTree(res.getBody());
    }

    ResponseEntity<String> call(String token, HttpMethod method, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return http.exchange("/api/v1" + path, method, new HttpEntity<>(body, headers), String.class);
    }
}
