package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * A document in the format of the BIR's Electronic Invoicing System (EIS e-invoice API Development Guide, JSON file
 * format version 2.1 of 30 July 2026, eis-cert.bir.gov.ph).
 *
 * <p>A system certified as a Computerized Accounting System (accreditation IDs starting 20, or 51 through a service
 * provider) sends one JSON per transaction classification of an invoice: VATable (01), zero-rated (02), VAT-exempt (03)
 * or local sales of a Registered Business Enterprise (04), with its items. All parts carry the invoice's own number
 * and each its own EIS unique ID (guide §5). A system certified as a POS or cash register (31, 32, 52) sends one JSON
 * with the sales of each classification and no items (§4.2).
 *
 * <p>What the guide leaves to the BIR's downloadable file format and to certification testing, and so is set per
 * deployment: the correction code of a credit memo ({@code correction-code}).
 */
final class BirEis {

    static final ZoneId MANILA = ZoneId.of("Asia/Manila");
    static final String UNREGISTERED = "00000000";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private BirEis() {
    }

    /**
     * How one application registered with the BIR sends its documents.
     *
     * @param accreditationId the EIS Cert Number, 8 characters; its first two say the kind of system
     * @param correctionCode  the CorrectionCd of a credit memo or adjustment document
     * @param msn             machine serial number, POS format only
     * @param min             machine identification number, POS format only
     */
    record Profile(String accreditationId, String correctionCode, String msn, String min) {

        static final Profile NONE = new Profile(UNREGISTERED, "", "", "");

        /** POS / cash register format (no items, mixed classifications in one JSON) or the CAS format. */
        boolean pos() {
            return accreditationId.startsWith("31") || accreditationId.startsWith("32") || accreditationId.startsWith("52");
        }

        boolean registered() {
            return !UNREGISTERED.equals(accreditationId);
        }
    }

    /** One document for the BIR: its EIS unique ID, classification and JSON text. */
    record Document(String eisUniqueId, String transClass, String json) {
    }

    /** VATable, zero-rated or VAT-exempt: an explicit class on the line, else from its tax code and rate. */
    static String transClass(Map<String, Object> line) {
        var explicit = line.get("taxClass");
        if (explicit != null && !String.valueOf(explicit).isBlank()) {
            return switch (String.valueOf(explicit)) {
                case "VATABLE" -> "01";
                case "ZERO_RATED" -> "02";
                case "RBE" -> "04";
                default -> "03";
            };
        }
        if (line.get("taxCode") == null) {
            return "03";
        }
        var tax = dec(line.get("taxAmount"));
        var rate = line.get("taxRate") == null ? null : dec(line.get("taxRate"));
        return (rate == null ? tax.signum() == 0 : rate.signum() == 0) ? "02" : "01";
    }

    /** Receipts for bills already invoiced are supplementary documents (RR 7-2024): the bill is the invoice. */
    static boolean supplementary(Map<String, Object> payload) {
        return "E_RECEIPT".equals(payload.get("documentType"));
    }

    /**
     * The BIR documents of one FAS document.
     *
     * @param payload  the system's own data of the document (see {@code BillService.payload})
     * @param sequence a number unique to this submission (its queue ID): the last part of the EIS unique IDs
     * @param previous the EIS unique IDs of the document this one cancels, by classification ("0" in the POS format)
     */
    @SuppressWarnings("unchecked")
    static List<Document> documents(Map<String, Object> payload, Profile profile, long sequence, Instant created, Map<String, String> previous,
            ObjectMapper json) {
        var date = LocalDate.parse(String.valueOf(payload.get("documentDate")));
        var cancel = "CANCEL".equals(payload.get("event"));
        var lines = (List<Map<String, Object>>) payload.getOrDefault("lines", List.of());
        var byClass = new TreeMap<String, List<Map<String, Object>>>();
        for (var l : lines) {
            byClass.computeIfAbsent(transClass(l), k -> new ArrayList<>()).add(l);
        }
        var createdAt = LocalDateTime.ofInstant(created, MANILA);
        var issued = createdAt.toLocalDate().equals(date) ? STAMP.format(createdAt) : DAY.format(date);
        var out = new ArrayList<Document>();
        if (profile.pos()) {
            var uid = uniqueId(date, profile, sequence, "0");
            var d = head(payload, profile, uid, issued, cancel ? "06" : "01", null, cancel, previous.get("0"));
            BigDecimal vatable = sum(byClass.get("01"), false), exempt = sum(byClass.get("03"), false), zero = sum(byClass.get("02"), false)
                    .add(sum(byClass.get("04"), false));
            var vat = sum(lines, true);
            var total = vatable.add(exempt).add(zero);
            d.put("VatSales", vatable);
            d.put("OtherTaxRev", money(BigDecimal.ZERO));
            d.put("ExemptSales", exempt);
            d.put("ZeroSales", zero);
            d.put("TotSalesAmt", total);
            d.put("Discount", noDiscount());
            d.put("TotNetSalesAftDisct", total);
            tail(d, total, vat, payload);
            d.put("Msn", profile.msn());
            d.put("Min", profile.min());
            out.add(new Document(uid, "0", write(json, d)));
            return out;
        }
        for (var e : byClass.entrySet()) {
            var uid = uniqueId(date, profile, sequence, e.getKey().substring(1));
            var d = head(payload, profile, uid, issued, cancel ? "03" : "01", e.getKey(), cancel, previous.get(e.getKey()));
            var items = new ArrayList<Map<String, Object>>();
            for (var l : e.getValue()) {
                var net = net(l);
                var discount = money(dec(l.get("discount")));
                var sales = net.add(discount);
                var qty = l.get("quantity") == null ? BigDecimal.ONE : dec(l.get("quantity"));
                var item = new LinkedHashMap<String, Object>();
                item.put("Nm", cut(text(l.get("description")), 100));
                item.put("Desc", l.get("billNumber") == null ? "" : "Bill " + l.get("billNumber"));
                item.put("Qty", qty.stripTrailingZeros().scale() <= 0 ? qty.toBigInteger() : qty);
                item.put("Unit", "");
                item.put("UnitCost", qty.signum() == 0 ? sales : sales.divide(qty, 4, RoundingMode.HALF_UP).stripTrailingZeros().setScale(2, RoundingMode.HALF_UP));
                item.put("SalesAmt", sales);
                item.put("RegDscntAmt", discount);
                item.put("SpeDscntAmt", money(BigDecimal.ZERO));
                item.put("NetSales", net);
                items.add(item);
            }
            var netTotal = sum(e.getValue(), false);
            d.put("ItemList", items);
            d.put("TotNetItemSales", netTotal);
            d.put("Discount", noDiscount());
            d.put("OtherTaxRev", money(BigDecimal.ZERO));
            d.put("TotNetSalesAftDisct", netTotal);
            tail(d, netTotal, sum(e.getValue(), true), payload);
            out.add(new Document(uid, e.getKey(), write(json, d)));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> head(Map<String, Object> payload, Profile profile, String uid, String issued, String docType, String transClass,
            boolean correction, String previous) {
        var d = new LinkedHashMap<String, Object>();
        d.put("CompInvoiceId", text(payload.get("documentNumber")));
        d.put("IssueDtm", issued);
        d.put("EisUniqueId", uid);
        d.put("DocType", docType);
        if (transClass != null) {
            d.put("TransClass", transClass);
        }
        d.put("CorrYN", correction ? "Y" : "N");
        d.put("CorrectionCd", correction ? profile.correctionCode() : "");
        d.put("PrevUniqueId", correction && previous != null ? previous : "");
        d.put("Rmk1", correction ? cut("Cancelled: " + text(payload.get("cancelReason")), 200) : "");
        var s = (Map<String, Object>) payload.getOrDefault("seller", Map.of());
        var sellerTin = tin(s.get("tin"), s.get("branchCode"));
        var seller = new LinkedHashMap<String, Object>();
        seller.put("Tin", sellerTin[0]);
        seller.put("BranchCd", sellerTin[1]);
        seller.put("Type", Boolean.FALSE.equals(s.get("vatRegistered")) ? "1" : "0");
        seller.put("RegNm", text(s.get("name")));
        seller.put("BusinessNm", text(s.get("businessName")));
        seller.put("Email", text(s.get("email")));
        seller.put("RegAddr", text(s.get("address")));
        d.put("SellerInfo", seller);
        var b = (Map<String, Object>) payload.getOrDefault("buyer", Map.of());
        var hasTin = !text(b.get("tin")).isBlank();
        var buyerTin = tin(b.get("tin"), null);
        var buyer = new LinkedHashMap<String, Object>();
        buyer.put("Tin", hasTin ? buyerTin[0] : "");
        buyer.put("BranchCd", hasTin ? buyerTin[1] : "");
        if (transClass == null) {
            buyer.put("Type", "");
        }
        buyer.put("RegNm", text(b.get("name")));
        buyer.put("BusinessNm", "");
        buyer.put("Email", text(b.get("email")));
        buyer.put("RegAddr", text(b.get("address")));
        d.put("BuyerInfo", buyer);
        return d;
    }

    @SuppressWarnings("unchecked")
    private static void tail(Map<String, Object> d, BigDecimal net, BigDecimal vat, Map<String, Object> payload) {
        d.put("VATAmt", vat);
        d.put("WithholdIncome", money(BigDecimal.ZERO));
        d.put("WithholdBusVAT", money(BigDecimal.ZERO));
        d.put("WithholdBusPT", money(BigDecimal.ZERO));
        d.put("OtherNonTaxCharge", money(BigDecimal.ZERO));
        d.put("NetAmtPay", net.add(vat));
        d.put("PtuNum", text(((Map<String, Object>) payload.getOrDefault("seller", Map.of())).get("ptiNumber")));
    }

    private static Map<String, Object> noDiscount() {
        var m = new LinkedHashMap<String, Object>();
        for (var k : List.of("ScAmt", "PwdAmt", "RegAmt", "SpeAmt")) {
            m.put(k, money(BigDecimal.ZERO));
        }
        m.put("Rmk2", "");
        return m;
    }

    /** Transaction date + accreditation ID + 8 letters and digits: here the submission's number and the classification. */
    static String uniqueId(LocalDate date, Profile profile, long sequence, String part) {
        var seq = Long.toString(sequence, 36).toUpperCase(java.util.Locale.ROOT);
        return DAY.format(date) + profile.accreditationId() + "0".repeat(Math.max(0, 7 - seq.length())) + seq + part;
    }

    /** The 9-digit TIN and the 5-digit branch code out of "000-123-456-00000" or its parts. */
    static String[] tin(Object tin, Object branch) {
        var digits = text(tin).replaceAll("\\D", "");
        var b = text(branch).replaceAll("\\D", "");
        if (b.isEmpty() && digits.length() > 9) {
            b = digits.substring(9);
        }
        b = b.length() > 5 ? b.substring(b.length() - 5) : "0".repeat(5 - b.length()) + b;
        return new String[] {digits.length() > 9 ? digits.substring(0, 9) : digits, b};
    }

    private static BigDecimal net(Map<String, Object> l) {
        return l.get("netAmount") != null ? money(dec(l.get("netAmount"))) : money(dec(l.get("total")).subtract(dec(l.get("taxAmount"))));
    }

    private static BigDecimal sum(List<Map<String, Object>> lines, boolean tax) {
        var t = BigDecimal.ZERO;
        for (var l : lines == null ? List.<Map<String, Object>>of() : lines) {
            t = t.add(tax ? money(dec(l.get("taxAmount"))) : net(l));
        }
        return money(t);
    }

    private static BigDecimal dec(Object v) {
        return v == null || String.valueOf(v).isBlank() ? BigDecimal.ZERO : new BigDecimal(String.valueOf(v));
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String text(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String write(ObjectMapper json, Map<String, Object> d) {
        try {
            return json.writeValueAsString(d);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // --- security (guide §6): JWS signature, AES-256 of the transmitted data, RSA of the sign-in, HMAC of every request ---

    /** JWS compact serialization, RSASSA-PKCS1-v1_5 with SHA-256, signed with the application's EIS key pair (§6.4). */
    static String jws(String keyId, String privateKeyBase64, String payload) {
        try {
            var enc = Base64.getUrlEncoder().withoutPadding();
            var header = "{\"kid\":\"" + keyId.replace("\"", "") + "\",\"alg\":\"RS256\"}";
            var signing = enc.encodeToString(header.getBytes(StandardCharsets.UTF_8)) + "." + enc.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
            var key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem(privateKeyBase64))));
            var sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(key);
            sig.update(signing.getBytes(StandardCharsets.US_ASCII));
            return signing + "." + enc.encodeToString(sig.sign());
        } catch (Exception e) {
            throw new IllegalStateException("The e-invoice could not be signed with the EIS key pair: " + e.getMessage(), e);
        }
    }

    /** AES-256, CBC, PKCS5 padding; the key is the 32-character text and the IV its first 16 characters (§6.5). */
    static String aesEncrypt(String key, String text) {
        return Base64.getEncoder().encodeToString(aes(Cipher.ENCRYPT_MODE, key, text.getBytes(StandardCharsets.UTF_8)));
    }

    static String aesDecrypt(String key, String base64) {
        return new String(aes(Cipher.DECRYPT_MODE, key, Base64.getDecoder().decode(base64.trim())), StandardCharsets.UTF_8);
    }

    private static byte[] aes(int mode, String key, byte[] data) {
        try {
            var c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(mode, new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES"), new IvParameterSpec(key.substring(0, 16).getBytes(StandardCharsets.UTF_8)));
            return c.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("AES-256 failed: " + e.getMessage(), e);
        }
    }

    /** RSA with the EIS public key, for the sign-in request only. */
    static String rsaEncrypt(String publicKeyBase64, String text) {
        try {
            var key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem(publicKeyBase64))));
            var c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            c.init(Cipher.ENCRYPT_MODE, key);
            return Base64.getEncoder().encodeToString(c.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("The sign-in data could not be encrypted with the EIS public key: " + e.getMessage(), e);
        }
    }

    /** "Bearer " + HMAC-SHA256 of date-time + HTTP method + path, in Base64 (§6.6). */
    static String hmac(String secret, String dateTime, String method, String path) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "Bearer " + Base64.getEncoder().encodeToString(mac.doFinal((dateTime + method + path).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** A key as Base64 with or without the PEM lines. */
    static String pem(String key) {
        return key.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
    }

    private static final char[] KEY_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    static String random(int length, char[] alphabet) {
        var sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(alphabet[RANDOM.nextInt(alphabet.length)]);
        }
        return sb.toString();
    }

    /** The 32-character key that protects the sign-in answer. */
    static String authKey() {
        return random(32, KEY_CHARS);
    }

    /** Accreditation ID + date + 12 random hexadecimal digits (§8.2.4.1). */
    static String submitId(String accreditationId, LocalDate today) {
        return accreditationId + "-" + DAY.format(today) + "-" + random(12, "0123456789abcdef".toCharArray());
    }

    static String stamp(Instant now) {
        return STAMP.format(LocalDateTime.ofInstant(now, MANILA));
    }
}

/**
 * The applications registered with the BIR, from the deployment's configuration (secrets never go in the database):
 * {@code fas.billing.eis.*} for billing's e-invoices and, when the cashier's system has its own certificate,
 * {@code fas.billing.eis.cashier.*} for cashier receipts (each value falls back to billing's).
 */
@Component
class BirEisSettings {

    record Application(BirEis.Profile profile, String baseUrl, String applicationId, String applicationKey, String userId, String password, String keyId,
            String privateKey, String publicKey) {

        /** What is still missing before anything can be transmitted. */
        List<String> missing() {
            var out = new ArrayList<String>();
            var values = new LinkedHashMap<String, String>();
            values.put("base-url", baseUrl);
            values.put("accreditation-id", profile.registered() ? profile.accreditationId() : "");
            values.put("application-id", applicationId);
            values.put("application-key", applicationKey);
            values.put("user-id", userId);
            values.put("password", password);
            values.put("key-id", keyId);
            values.put("private-key", privateKey);
            values.put("public-key", publicKey);
            values.forEach((k, v) -> {
                if (v == null || v.isBlank()) {
                    out.add(k);
                }
            });
            return out;
        }
    }

    static final String PREFIX = "fas.billing.eis.";
    private final Environment env;

    BirEisSettings(Environment env) {
        this.env = env;
    }

    Application application(String docType) {
        var cashier = "CASH_RCPT".equals(docType);
        var id = get(cashier, "accreditation-id");
        if (id.isBlank() || id.length() != 8) {
            id = BirEis.UNREGISTERED;
        }
        return new Application(new BirEis.Profile(id, get(cashier, "correction-code"), get(cashier, "msn"), get(cashier, "min")), get(cashier, "base-url"),
                get(cashier, "application-id"), get(cashier, "application-key"), get(cashier, "user-id"), get(cashier, "password"), get(cashier, "key-id"),
                get(cashier, "private-key"), get(cashier, "public-key"));
    }

    BirEis.Profile profile(String docType) {
        return application(docType).profile();
    }

    Duration resultWait() {
        return Duration.parse(env.getProperty(PREFIX + "result-wait", "PT2S"));
    }

    private String get(boolean cashier, String name) {
        var v = cashier ? env.getProperty(PREFIX + "cashier." + name) : null;
        if (v == null || v.isBlank()) {
            v = env.getProperty(PREFIX + name, "");
        }
        return v.trim();
    }
}

/**
 * The BIR's EIS e-invoice API (guide §7): sign in for a 6-hour token and session key, send the signed and encrypted
 * e-invoices under a submit ID, and ask for the result of that submit ID until the BIR has verified them.
 * Active when {@code fas.billing.eis.base-url} is set (the certification site is https://eis-cert.bir.gov.ph/api).
 */
@Component
@Primary
@ConditionalOnProperty(name = "fas.billing.eis.base-url")
class BirEisTransport implements EisTransport {

    private record Session(String token, String sessionKey, Instant expires) {
    }

    private final BirEisSettings settings;
    private final ObjectMapper json;
    private final BusinessClock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    BirEisTransport(BirEisSettings settings, ObjectMapper json, BusinessClock clock) {
        this.settings = settings;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public boolean invoicesOnly() {
        return true;
    }

    @Override
    public Result send(Request r) {
        var app = settings.application(r.docType());
        var missing = app.missing();
        if (!missing.isEmpty()) {
            return new Result(Outcome.RETRY, null, "The connection to BIR EIS is not complete; set " + BirEisSettings.PREFIX + String.join(", ", missing), r.submitId());
        }
        var submitId = r.submitId();
        try {
            if (submitId == null) {
                submitId = BirEis.submitId(app.profile().accreditationId(), LocalDate.now(BirEis.MANILA));
                var signed = r.documents().stream().map(d -> BirEis.jws(app.keyId(), app.privateKey(), d)).toList();
                var error = submit(app, submitId, String.join(",", signed), true);
                if (error != null) {
                    return new Result(Outcome.RETRY, null, error, null);
                }
                var wait = settings.resultWait();
                if (!wait.isZero()) {
                    Thread.sleep(wait.toMillis());
                }
            }
            return result(app, submitId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(Outcome.RETRY, null, "Interrupted", submitId);
        } catch (Exception e) {
            return new Result(Outcome.RETRY, null, "BIR EIS could not be reached: " + e.getMessage(), submitId);
        }
    }

    /** Null when the BIR received the submission, else why not. */
    private String submit(BirEisSettings.Application app, String submitId, String jwsList, boolean retryOnToken) throws Exception {
        var s = session(app, false);
        var body = new LinkedHashMap<String, Object>();
        body.put("submitId", submitId);
        body.put("data", BirEis.aesEncrypt(s.sessionKey(), jwsList));
        var res = call(app, "POST", "/invoices", s, json.writeValueAsString(body));
        if ("1".equals(res.path("status").asText())) {
            return null;
        }
        var code = res.path("errorDetails").path("errorCode").asText();
        if ("E14".equals(code)) {
            return null; // this submit ID is already with the BIR: go on to its result
        }
        if (retryOnToken && ("E03".equals(code) || "E02".equals(code))) {
            sessions.remove(app.profile().accreditationId());
            return submit(app, submitId, jwsList, false);
        }
        return "BIR EIS did not receive it: " + code + " " + res.path("errorDetails").path("errorMessage").asText();
    }

    private Result result(BirEisSettings.Application app, String submitId) throws Exception {
        var s = session(app, false);
        var res = call(app, "GET", "/invoice_result/" + submitId, s, null);
        if (!"1".equals(res.path("status").asText())) {
            var code = res.path("errorDetails").path("errorCode").asText();
            if ("E03".equals(code) || "E02".equals(code)) {
                sessions.remove(app.profile().accreditationId());
            }
            return new Result(Outcome.RETRY, null, "BIR EIS did not give the result: " + code + " " + res.path("errorDetails").path("errorMessage").asText(), submitId);
        }
        var data = json.readTree(BirEis.aesDecrypt(s.sessionKey(), res.path("data").asText()));
        var ack = data.path("ackId").asText(null);
        switch (data.path("processStatusCode").asText()) {
            case "02":
                return new Result(Outcome.PENDING, ack, "Received by the BIR; verification in progress", submitId);
            case "03": {
                var why = data.path("failReasonStatusCode").asText();
                if ("FRS001".equals(why)) {
                    return new Result(Outcome.RETRY, ack, "BIR EIS does not know submit ID " + submitId + "; it is sent again", null);
                }
                return new Result(Outcome.REJECTED, ack, "BIR EIS could not process the submission (" + why + ")", submitId);
            }
            default:
        }
        var docs = data.has("processedDocuments") ? data.path("processedDocuments") : data.path("processDocuments");
        var failed = new ArrayList<String>();
        for (var d : docs) {
            if (!"SUC001".equals(d.path("resultStatusCode").asText())) {
                failed.add(d.path("invoiceUid").asText() + ": " + d.path("resultStatusCode").asText() + " " + d.path("description").asText(""));
            }
        }
        if (failed.isEmpty() && data.path("failCountQuantity").asInt(0) == 0) {
            return new Result(Outcome.ACCEPTED, ack, null, submitId);
        }
        return new Result(Outcome.REJECTED, ack, failed.isEmpty() ? "BIR EIS reported failed documents" : String.join("; ", failed), submitId);
    }

    private Session session(BirEisSettings.Application app, boolean force) throws Exception {
        var key = app.profile().accreditationId();
        var s = sessions.get(key);
        if (!force && s != null && s.expires().isAfter(clock.now())) {
            return s;
        }
        var authKey = BirEis.authKey();
        var sign = new LinkedHashMap<String, Object>();
        sign.put("userId", app.userId());
        sign.put("password", app.password());
        sign.put("authKey", authKey);
        var body = new LinkedHashMap<String, Object>();
        body.put("data", BirEis.rsaEncrypt(app.publicKey(), json.writeValueAsString(sign)));
        body.put("forceRefreshToken", String.valueOf(force));
        var res = call(app, "POST", "/authentication", null, json.writeValueAsString(body));
        if (!"1".equals(res.path("status").asText())) {
            throw new IllegalStateException("sign-in refused: " + res.path("errorDetails").path("errorCode").asText() + " "
                    + res.path("errorDetails").path("errorMessage").asText());
        }
        var data = json.readTree(BirEis.aesDecrypt(authKey, res.path("data").asText()));
        // a token lasts 6 hours; it is renewed a little before
        s = new Session(data.path("authToken").asText(), data.path("sessionKey").asText(), clock.now().plus(Duration.ofMinutes(330)));
        sessions.put(key, s);
        return s;
    }

    /** One request with the headers of guide §6.6: the HMAC is keyed by the application key before sign-in, the session key after. */
    private JsonNode call(BirEisSettings.Application app, String method, String path, Session s, String body) throws Exception {
        var uri = URI.create(app.baseUrl().replaceAll("/+$", "") + path);
        var dateTime = BirEis.stamp(Instant.now());
        var b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60))
                .header("accreditationId", app.profile().accreditationId()).header("applicationId", app.applicationId())
                .header("datetime", dateTime).header("Content-Type", "application/json; charset=utf-8")
                .header("authorization", BirEis.hmac(s == null ? app.applicationKey() : s.sessionKey(), dateTime, method, uri.getRawPath()));
        if (s != null) {
            b.header("authToken", s.token());
        }
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        var res = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return json.readTree(res.body());
        } catch (Exception e) {
            throw new IllegalStateException("HTTP " + res.statusCode() + " from " + uri.getPath());
        }
    }
}
