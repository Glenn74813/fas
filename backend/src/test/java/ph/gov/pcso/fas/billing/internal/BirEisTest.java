package ph.gov.pcso.fas.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Cipher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The BIR's e-invoice format and API (EIS e-invoice API Development Guide, JSON format 2.1), against a stand-in for the
 * BIR's server that checks what the guide says the BIR checks: the HMAC of every request, the RSA-encrypted sign-in,
 * the AES-256 encryption with the session key and the JWS signature of each e-invoice.
 */
class BirEisTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final BirEis.Profile CAS = new BirEis.Profile("20146IT4", "01", "", "");
    static final BirEis.Profile POS = new BirEis.Profile("32146IT4", "01", "MSN-1", "MIN-1");

    static Map<String, Object> line(String description, String qty, String unitPrice, String net, String taxCode, String rate, String tax, String total) {
        var m = new LinkedHashMap<String, Object>();
        m.put("description", description);
        m.put("quantity", qty);
        m.put("unitPrice", unitPrice);
        m.put("discount", "0.00");
        m.put("netAmount", net);
        m.put("taxCode", taxCode);
        m.put("taxRate", rate);
        m.put("taxAmount", tax);
        m.put("total", total);
        return m;
    }

    static Map<String, Object> invoice(String event) {
        var m = new LinkedHashMap<String, Object>();
        m.put("documentType", "E_INVOICE");
        m.put("event", event);
        m.put("documentNumber", "EI-OPR-2026-000042");
        m.put("documentDate", "2026-12-07");
        var seller = new LinkedHashMap<String, Object>();
        seller.put("tin", "000-111-222-00000");
        seller.put("name", "Synthetic Seller (test)");
        seller.put("address", "Test address");
        seller.put("branchCode", "000");
        seller.put("email", "seller@example.test");
        seller.put("ptiNumber", "PTI-TEST-0001");
        m.put("seller", seller);
        m.put("buyer", new LinkedHashMap<>(Map.of("name", "Synthetic Buyer", "tin", "123-456-789-00001", "address", "12 Test Street", "email", "buyer@example.test")));
        m.put("lines", List.of(line("Rent of space", "2", "500", "1000.00", "VAT", "0.12", "120.00", "1120.00"),
                line("Export service", "1", "300", "300.00", "ZERO", "0", "0.00", "300.00"), line("Exempt fee", "1", "50", "50.00", null, null, "0.00", "50.00")));
        m.put("taxTotal", "120.00");
        m.put("total", "1470.00");
        if ("CANCEL".equals(event)) {
            m.put("cancelReason", "Issued in error");
        }
        return m;
    }

    @Test
    void anInvoiceOfACasIsOneJsonPerTransactionClassificationWithItsItems() throws Exception {
        var docs = BirEis.documents(invoice("ISSUE"), CAS, 205, Instant.parse("2026-12-07T02:00:00Z"), Map.of(), JSON);
        assertThat(docs).extracting(BirEis.Document::transClass).containsExactly("01", "02", "03");
        assertThat(docs).extracting(BirEis.Document::eisUniqueId).containsExactly("2026120720146IT4000005P1", "2026120720146IT4000005P2", "2026120720146IT4000005P3")
                .allMatch(id -> id.length() == 24);
        var vatable = JSON.readTree(docs.get(0).json());
        assertThat(vatable.path("CompInvoiceId").asText()).isEqualTo("EI-OPR-2026-000042");   // every part carries the invoice's own number
        assertThat(vatable.path("IssueDtm").asText()).isEqualTo("20261207100000");             // Manila time
        assertThat(vatable.path("DocType").asText()).isEqualTo("01");
        assertThat(vatable.path("TransClass").asText()).isEqualTo("01");
        assertThat(vatable.path("CorrYN").asText()).isEqualTo("N");
        assertThat(vatable.path("SellerInfo").path("Tin").asText()).isEqualTo("000111222");
        assertThat(vatable.path("SellerInfo").path("BranchCd").asText()).isEqualTo("00000");
        assertThat(vatable.path("SellerInfo").path("Type").asText()).isEqualTo("0");
        assertThat(vatable.path("BuyerInfo").path("Tin").asText()).isEqualTo("123456789");
        assertThat(vatable.path("BuyerInfo").path("BranchCd").asText()).isEqualTo("00001");
        assertThat(vatable.path("BuyerInfo").path("Email").asText()).isEqualTo("buyer@example.test");
        var item = vatable.path("ItemList").get(0);
        assertThat(item.path("Nm").asText()).isEqualTo("Rent of space");
        assertThat(item.path("Qty").asInt()).isEqualTo(2);
        assertThat(item.path("UnitCost").decimalValue()).isEqualByComparingTo("500");
        assertThat(item.path("NetSales").decimalValue()).isEqualByComparingTo("1000");
        assertThat(vatable.path("TotNetItemSales").decimalValue()).isEqualByComparingTo("1000");
        assertThat(vatable.path("TotNetSalesAftDisct").decimalValue()).isEqualByComparingTo("1000");
        assertThat(vatable.path("VATAmt").decimalValue()).isEqualByComparingTo("120");
        assertThat(vatable.path("NetAmtPay").decimalValue()).isEqualByComparingTo("1120");
        assertThat(vatable.path("PtuNum").asText()).isEqualTo("PTI-TEST-0001");
        // the parts add up to the invoice
        var sum = BigDecimal.ZERO;
        for (var d : docs) {
            sum = sum.add(JSON.readTree(d.json()).path("NetAmtPay").decimalValue());
        }
        assertThat(sum).isEqualByComparingTo("1470");
        assertThat(JSON.readTree(docs.get(2).json()).path("VATAmt").decimalValue()).isEqualByComparingTo("0");
    }

    @Test
    void aCancellationIsACreditMemoThatNamesTheInvoiceItCorrects() throws Exception {
        var previous = Map.of("01", "2026120720146IT4000005P1", "02", "2026120720146IT4000005P2", "03", "2026120720146IT4000005P3");
        var docs = BirEis.documents(invoice("CANCEL"), CAS, 206, Instant.parse("2026-12-08T02:00:00Z"), previous, JSON);
        var cm = JSON.readTree(docs.get(0).json());
        assertThat(cm.path("DocType").asText()).isEqualTo("03");
        assertThat(cm.path("CorrYN").asText()).isEqualTo("Y");
        assertThat(cm.path("CorrectionCd").asText()).isEqualTo("01");
        assertThat(cm.path("PrevUniqueId").asText()).isEqualTo("2026120720146IT4000005P1");
        assertThat(cm.path("IssueDtm").asText()).isEqualTo("20261207");   // queued on another day: the document's date
        assertThat(cm.path("Rmk1").asText()).contains("Issued in error");
    }

    @Test
    void aCashRegisterSendsOneJsonWithTheSalesOfEachClassificationAndNoItems() throws Exception {
        var docs = BirEis.documents(invoice("ISSUE"), POS, 7, Instant.parse("2026-12-07T02:00:00Z"), Map.of(), JSON);
        assertThat(docs).hasSize(1);
        var d = JSON.readTree(docs.get(0).json());
        assertThat(d.has("ItemList")).isFalse();
        assertThat(d.has("TransClass")).isFalse();
        assertThat(d.path("VatSales").decimalValue()).isEqualByComparingTo("1000");
        assertThat(d.path("ZeroSales").decimalValue()).isEqualByComparingTo("300");
        assertThat(d.path("ExemptSales").decimalValue()).isEqualByComparingTo("50");
        assertThat(d.path("TotSalesAmt").decimalValue()).isEqualByComparingTo("1350");
        assertThat(d.path("VATAmt").decimalValue()).isEqualByComparingTo("120");
        assertThat(d.path("NetAmtPay").decimalValue()).isEqualByComparingTo("1470");
        assertThat(d.path("Msn").asText()).isEqualTo("MSN-1");
        assertThat(d.path("EisUniqueId").asText()).isEqualTo("2026120732146IT400000070");
        var adjust = JSON.readTree(BirEis.documents(invoice("CANCEL"), POS, 8, Instant.parse("2026-12-07T03:00:00Z"), Map.of("0", "2026120732146IT400000070"), JSON)
                .get(0).json());
        assertThat(adjust.path("DocType").asText()).isEqualTo("06");
        assertThat(adjust.path("PrevUniqueId").asText()).isEqualTo("2026120732146IT400000070");
    }

    @Test
    void theSecurityOfTheGuide() throws Exception {
        var pair = keys();
        var jws = BirEis.jws("Akeypair00", b64(pair.getPrivate().getEncoded()), "{\"a\":1}");
        var parts = jws.split("\\.");
        assertThat(parts).hasSize(3);
        assertThat(new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8)).contains("\"alg\":\"RS256\"").contains("\"kid\":\"Akeypair00\"");
        assertThat(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)).isEqualTo("{\"a\":1}");
        var verify = Signature.getInstance("SHA256withRSA");
        verify.initVerify(pair.getPublic());
        verify.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verify.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();

        var key = "#Go(YD3aiML3tTCGArQtFd(e$691c%jk";   // the guide's sample session key
        assertThat(BirEis.aesDecrypt(key, BirEis.aesEncrypt(key, "Ñ e-invoice"))).isEqualTo("Ñ e-invoice");
        // HMAC-SHA256 of date-time + method + path with the key, Base64, after "Bearer " (RFC 4231 test vector shape)
        assertThat(BirEis.hmac("key", "The quick brown fox ", "jumps over ", "the lazy dog")).isEqualTo("Bearer 97yD9DBThCSxMpjmqm+xQ+9NWaFJRhdZl0edvC0aPNg=");
        assertThat(BirEis.submitId("20146IT4", LocalDate.of(2026, 12, 7))).matches("20146IT4-20261207-[0-9a-f]{12}");
        assertThat(BirEis.authKey()).hasSize(32);
        assertThat(BirEis.tin("123-456-789", "00002")).containsExactly("123456789", "00002");
    }

    // --- the API, against a stand-in for the BIR's server ---

    HttpServer server;
    KeyPair eisKeys;       // the EIS's own key pair: its public key encrypts the sign-in
    KeyPair appKeys;       // the application's EIS key pair: its private key signs each e-invoice
    final String sessionKey = "zsmV5%Yc9zOAIINQG)40R3YN@FFM(kXz";
    final String token = "G6SE9E5PS2JAOJHIK5O6XQUR4XKEC3JQ";
    final List<JsonNode> received = new ArrayList<>();
    final List<String> statuses = new ArrayList<>();   // the processStatusCode of each inquiry, in turn
    String failWith;
    int signIns;

    @BeforeEach
    void start() throws Exception {
        eisKeys = keys();
        appKeys = keys();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/authentication", x -> answer(x, () -> {
            check(x, "X8TD8UUEDTK7", false);
            var rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            rsa.init(Cipher.DECRYPT_MODE, eisKeys.getPrivate());
            var sign = JSON.readTree(rsa.doFinal(Base64.getDecoder().decode(JSON.readTree(x.getRequestBody()).path("data").asText())));
            assertThat(sign.path("userId").asText()).isEqualTo("tester");
            assertThat(sign.path("password").asText()).isEqualTo("synthetic-password");
            signIns++;
            var data = JSON.writeValueAsString(Map.of("accreditationId", "20146IT4", "userId", "tester", "authToken", token, "sessionKey", sessionKey,
                    "tokenExpiry", "2026-12-07T16:00:00"));
            return "{\"status\":\"1\",\"data\":\"" + BirEis.aesEncrypt(sign.path("authKey").asText(), data) + "\"}";
        }));
        server.createContext("/api/invoices", x -> answer(x, () -> {
            check(x, sessionKey, true);
            var body = JSON.readTree(x.getRequestBody());
            assertThat(body.path("submitId").asText()).matches("20146IT4-\\d{8}-[0-9a-f]{12}");
            for (var jws : BirEis.aesDecrypt(sessionKey, body.path("data").asText()).split(",")) {
                var parts = jws.split("\\.");
                var verify = Signature.getInstance("SHA256withRSA");
                verify.initVerify(appKeys.getPublic());
                verify.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
                assertThat(verify.verify(Base64.getUrlDecoder().decode(parts[2]))).as("JWS signature").isTrue();
                received.add(JSON.readTree(Base64.getUrlDecoder().decode(parts[1])));
            }
            var data = JSON.writeValueAsString(Map.of("refSubmitId", body.path("submitId").asText(), "ackId", "BIR-20261207100000-00001"));
            return "{\"status\":\"1\",\"data\":\"" + BirEis.aesEncrypt(sessionKey, data) + "\"}";
        }));
        server.createContext("/api/invoice_result/", x -> answer(x, () -> {
            check(x, sessionKey, true);
            var status = statuses.isEmpty() ? "01" : statuses.remove(0);
            var data = new LinkedHashMap<String, Object>();
            data.put("refSubmitId", x.getRequestURI().getPath().substring("/api/invoice_result/".length()));
            data.put("ackId", "BIR-20261207100000-00001");
            data.put("processStatusCode", status);
            if ("01".equals(status)) {
                var docs = new ArrayList<Map<String, Object>>();
                for (var r : received) {
                    docs.add(failWith == null ? Map.of("invoiceUid", r.path("EisUniqueId").asText(), "resultStatusCode", "SUC001")
                            : Map.of("invoiceUid", r.path("EisUniqueId").asText(), "resultStatusCode", failWith, "description", "Seller TIN error"));
                }
                data.put("failCountQuantity", failWith == null ? 0 : docs.size());
                data.put("processedDocuments", docs);
            }
            return "{\"status\":\"1\",\"data\":\"" + BirEis.aesEncrypt(sessionKey, JSON.writeValueAsString(data)) + "\"}";
        }));
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    interface Handler {
        String get() throws Exception;
    }

    private void answer(HttpExchange x, Handler h) {
        try {
            String body;
            try {
                body = h.get();
            } catch (AssertionError | Exception e) {
                body = "{\"status\":\"0\",\"errorDetails\":{\"errorCode\":\"E99\",\"errorMessage\":" + JSON.writeValueAsString(String.valueOf(e.getMessage())) + "}}";
            }
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(200, bytes.length);
            x.getResponseBody().write(bytes);
            x.close();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The headers of guide §6.6: the HMAC is of date-time + method + path, keyed by the application key or the session key. */
    private void check(HttpExchange x, String secret, boolean withToken) {
        var h = x.getRequestHeaders();
        assertThat(h.getFirst("accreditationId")).isEqualTo("20146IT4");
        assertThat(h.getFirst("applicationId")).isEqualTo("60xLDIL1");
        assertThat(h.getFirst("datetime")).matches("\\d{14}");
        assertThat(h.getFirst("authorization")).as("HMAC").isEqualTo(BirEis.hmac(secret, h.getFirst("datetime"), x.getRequestMethod(), x.getRequestURI().getPath()));
        if (withToken) {
            assertThat(h.getFirst("authToken")).isEqualTo(token);
        }
    }

    private BirEisTransport transport() {
        var env = new MockEnvironment().withProperty("fas.billing.eis.base-url", "http://127.0.0.1:" + server.getAddress().getPort() + "/api")
                .withProperty("fas.billing.eis.accreditation-id", "20146IT4").withProperty("fas.billing.eis.application-id", "60xLDIL1")
                .withProperty("fas.billing.eis.application-key", "X8TD8UUEDTK7").withProperty("fas.billing.eis.user-id", "tester")
                .withProperty("fas.billing.eis.password", "synthetic-password").withProperty("fas.billing.eis.key-id", "Akeypair00")
                .withProperty("fas.billing.eis.private-key", b64(appKeys.getPrivate().getEncoded()))
                .withProperty("fas.billing.eis.public-key", "-----BEGIN PUBLIC KEY-----\n" + b64(eisKeys.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----")
                .withProperty("fas.billing.eis.result-wait", "PT0S");
        return new BirEisTransport(new BirEisSettings(env), JSON, new BusinessClock(Clock.systemUTC()));
    }

    private List<String> documents() {
        return BirEis.documents(invoice("ISSUE"), CAS, 205, Instant.now(), Map.of(), JSON).stream().map(BirEis.Document::json).toList();
    }

    @Test
    void signsInSendsTheSignedInvoicesAndAsksForTheResult() {
        var t = transport();
        var r = t.send(new EisTransport.Request("E_INVOICE", "{}", documents(), null));
        assertThat(r.message()).isNull();
        assertThat(r.outcome()).isEqualTo(EisTransport.Outcome.ACCEPTED);
        assertThat(r.ackRef()).isEqualTo("BIR-20261207100000-00001");
        assertThat(r.submitId()).startsWith("20146IT4-");
        assertThat(received).hasSize(3).extracting(n -> n.path("TransClass").asText()).containsExactly("01", "02", "03");
        // the token is kept for the next submission
        assertThat(t.send(new EisTransport.Request("E_INVOICE", "{}", documents(), null)).outcome()).isEqualTo(EisTransport.Outcome.ACCEPTED);
        assertThat(signIns).isEqualTo(1);
        assertThat(t.invoicesOnly()).isTrue();
    }

    @Test
    void waitsWhileTheBirIsVerifyingAndThenAsksAgainWithoutSendingTwice() {
        var t = transport();
        statuses.add("02");
        var pending = t.send(new EisTransport.Request("E_INVOICE", "{}", documents(), null));
        assertThat(pending.outcome()).isEqualTo(EisTransport.Outcome.PENDING);
        assertThat(received).hasSize(3);
        var done = t.send(new EisTransport.Request("E_INVOICE", "{}", documents(), pending.submitId()));
        assertThat(done.outcome()).isEqualTo(EisTransport.Outcome.ACCEPTED);
        assertThat(done.submitId()).isEqualTo(pending.submitId());
        assertThat(received).hasSize(3);   // asked for the result only
    }

    @Test
    void reportsWhatTheBirRejectedAndWhatIsMissingBeforeItCanConnect() {
        failWith = "ERR001";
        var r = transport().send(new EisTransport.Request("E_INVOICE", "{}", documents(), null));
        assertThat(r.outcome()).isEqualTo(EisTransport.Outcome.REJECTED);
        assertThat(r.message()).contains("ERR001").contains("Seller TIN error").contains("2026");
        var bare = new BirEisTransport(new BirEisSettings(new MockEnvironment().withProperty("fas.billing.eis.base-url", "http://127.0.0.1:1/api")), JSON,
                new BusinessClock(Clock.systemUTC()));
        var missing = bare.send(new EisTransport.Request("E_INVOICE", "{}", documents(), null));
        assertThat(missing.outcome()).isEqualTo(EisTransport.Outcome.RETRY);
        assertThat(missing.message()).contains("accreditation-id").contains("private-key");
    }

    private static KeyPair keys() throws Exception {
        var g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        return g.generateKeyPair();
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
