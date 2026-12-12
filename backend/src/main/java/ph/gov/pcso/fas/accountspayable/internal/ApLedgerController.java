package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.shared.error.DomainException;

/** A/P entries to the general ledger (TOR 14.1, 14.2) and supplier confirmations (TOR 14.3). */
@RestController
@RequestMapping("/api/v1/ap")
class ApLedgerController {

    private final ApLedgerReports reports;
    private final DailyPostingProof proof;
    private final SupplierConfirmations confirmations;

    ApLedgerController(ApLedgerReports reports, DailyPostingProof proof, SupplierConfirmations confirmations) {
        this.reports = reports;
        this.proof = proof;
        this.confirmations = confirmations;
    }

    record ReviewInput(String note, Long rowVersion) {
    }

    record SendInput(String email, Long rowVersion) {
    }

    record NoteInput(String note, Long rowVersion) {
    }

    record CountView(int count) {
    }

    /** TOR 14.1: every posting to the payables control and clearing accounts for a day or range, with day totals. */
    @GetMapping("/ledger")
    public ApLedgerReports.ApLedger ledger(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return reports.ledger(from, to, fund, dimensionUnitId, dimensionAsOf);
    }

    @GetMapping("/ledger.csv")
    public ResponseEntity<byte[]> ledgerCsv(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        var l = reports.ledger(from, to, fund, dimensionUnitId, dimensionAsOf);
        return csv(reports.ledgerCsv(l), "ap-ledger-" + l.from() + "-" + l.to() + ".csv");
    }

    /** TOR 14.1: the daily posting proofs of a range, latest first. */
    @GetMapping("/daily-postings")
    public List<DailyPostingProof.Day> dailyPostings(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return proof.list(from, to);
    }

    @GetMapping("/daily-postings/{date}")
    public DailyPostingProof.Day dailyPosting(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return proof.get(date);
    }

    /** Runs the proof of a day now (again). */
    @PostMapping("/daily-postings/{date}/run")
    public DailyPostingProof.Day runDailyPosting(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return proof.runNow(date);
    }

    /** The accountant's review, by someone other than the person who ran it. */
    @PostMapping("/daily-postings/{date}/review")
    public DailyPostingProof.Day reviewDailyPosting(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestBody ReviewInput in) {
        return proof.review(date, in.note(), in.rowVersion());
    }

    /** TOR 14.2: GL postings totalled by account, day and source document, with the journals for drill-down. */
    @GetMapping("/gl-postings")
    public ApLedgerReports.GlSummary glPostings(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String source, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return reports.summary(from, to, fund, source, dimensionUnitId, dimensionAsOf);
    }

    @GetMapping("/gl-postings.csv")
    public ResponseEntity<byte[]> glPostingsCsv(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String source, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        var s = reports.summary(from, to, fund, source, dimensionUnitId, dimensionAsOf);
        return csv(reports.summaryCsv(s), "gl-postings-" + s.from() + "-" + s.to() + ".csv");
    }

    // --- TOR 14.3: supplier confirmations ---

    /** Suppliers whose balance per books is at least an amount, with their open items (the batch preview). */
    @GetMapping("/confirmations/balances")
    public List<SupplierConfirmations.Balance> confirmationBalances(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) BigDecimal minBalance) {
        return confirmations.balances(asOf, minBalance);
    }

    /** One supplier's balance per books and open items. */
    @GetMapping("/confirmations/balances/{supplierId}")
    public SupplierConfirmations.Balance confirmationBalance(@PathVariable UUID supplierId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return confirmations.balance(supplierId, asOf);
    }

    @PostMapping("/confirmations/batch")
    public SupplierConfirmations.BatchResult prepareConfirmations(@RequestBody SupplierConfirmations.BatchInput in) {
        return confirmations.prepare(in);
    }

    /** The register: letters sent, replied, agreed, disputed and outstanding. */
    @GetMapping("/confirmations")
    public SupplierConfirmations.Register confirmationRegister(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String status) {
        return confirmations.register(from, to, status);
    }

    @GetMapping("/confirmations.csv")
    public ResponseEntity<byte[]> confirmationRegisterCsv(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String status) {
        var r = confirmations.register(from, to, status);
        return csv(confirmations.registerCsv(r), "supplier-confirmations-" + r.from() + "-" + r.to() + ".csv");
    }

    @GetMapping("/confirmations/{id}")
    public SupplierConfirmations.Letter confirmation(@PathVariable UUID id) {
        return confirmations.get(id);
    }

    @PostMapping("/confirmations/{id}/send")
    public SupplierConfirmations.Letter sendConfirmation(@PathVariable UUID id, @RequestBody(required = false) SendInput in) {
        return confirmations.send(id, in == null ? null : in.email(), in == null ? null : in.rowVersion());
    }

    @PostMapping("/confirmations/{id}/mark-sent")
    public SupplierConfirmations.Letter markConfirmationSent(@PathVariable UUID id) {
        return confirmations.markSent(id);
    }

    @PostMapping("/confirmations/{id}/reply")
    public SupplierConfirmations.Letter recordConfirmationReply(@PathVariable UUID id, @RequestBody SupplierConfirmations.ReplyInput in,
            @RequestParam(required = false) Long rowVersion) {
        return confirmations.recordReply(id, in, rowVersion);
    }

    /** The second request of a letter now due: e-mailed, or recorded as printed when the supplier has no e-mail address. */
    @PostMapping("/confirmations/{id}/second-request")
    public SupplierConfirmations.Letter confirmationSecondRequest(@PathVariable UUID id, @RequestBody(required = false) NoteInput in) {
        return confirmations.secondRequest(id, in == null ? null : in.rowVersion());
    }

    @PostMapping("/confirmations/{id}/resolve")
    public SupplierConfirmations.Letter resolveConfirmation(@PathVariable UUID id, @RequestBody NoteInput in) {
        return confirmations.resolve(id, in.note(), in.rowVersion());
    }

    @PostMapping("/confirmations/{id}/cancel")
    public SupplierConfirmations.Letter cancelConfirmation(@PathVariable UUID id, @RequestBody NoteInput in) {
        return confirmations.cancel(id, in.note(), in.rowVersion());
    }

    /** Sends the second requests now due (also done each morning). */
    @PostMapping("/confirmations/second-requests")
    public CountView sendSecondRequests() {
        return new CountView(confirmations.secondRequests());
    }

    private static ResponseEntity<byte[]> csv(String text, String name) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(text.getBytes(StandardCharsets.UTF_8));
    }
}

/** The supplier's online copy of a confirmation letter and its reply form. No sign-in; the link's token is the key. */
@RestController
@io.swagger.v3.oas.annotations.Hidden // a web page for suppliers, not part of the FAS API
class SupplierConfirmationPageController {

    private final SupplierConfirmations confirmations;

    SupplierConfirmationPageController(SupplierConfirmations confirmations) {
        this.confirmations = confirmations;
    }

    @GetMapping(value = "/supplier-confirmation/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> page(@PathVariable String token) {
        var l = confirmations.online(token);
        if (l == null) {
            return html(404, ConfirmationPage.notFound());
        }
        return html(200, ConfirmationPage.html(l, null, null));
    }

    @PostMapping(value = "/supplier-confirmation/{token}", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> reply(@PathVariable String token, @RequestParam MultiValueMap<String, String> form) {
        BigDecimal balance = null;
        var b = form.getFirst("balance");
        String error = null;
        if (b != null && !b.isBlank()) {
            try {
                balance = new BigDecimal(b.trim().replace(",", "").replace("₱", ""));
            } catch (NumberFormatException e) {
                error = "Give your balance as an amount, e.g. 12,345.67";
            }
        }
        if (error == null) {
            try {
                confirmations.replyOnline(token, new SupplierConfirmations.ReplyInput(form.getFirst("result"), balance, form.getFirst("explanation"),
                        form.getFirst("reference"), form.getFirst("name"), "ONLINE", null));
            } catch (ph.gov.pcso.fas.shared.error.Errors.NotFound e) {
                return html(404, ConfirmationPage.notFound());
            } catch (DomainException e) {
                error = e.getMessage();
            }
        }
        var l = confirmations.online(token, false); // showing it again after the post is not another view
        if (l == null) {
            return html(404, ConfirmationPage.notFound());
        }
        return html(error == null ? 200 : 400, ConfirmationPage.html(l, error, error == null ? null : form));
    }

    private static ResponseEntity<String> html(int status, String body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex, nofollow").contentType(MediaType.TEXT_HTML)
                .body(body);
    }
}

/** The page a supplier sees: the letter, the items making up the balance, and the reply form (no scripts). */
final class ConfirmationPage {

    private ConfirmationPage() {
    }

    static String html(SupplierConfirmations.OnlineLetter l, String error, MultiValueMap<String, String> form) {
        var sb = new StringBuilder(6000);
        sb.append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<meta name=\"robots\" content=\"noindex, nofollow\"><title>Confirmation letter ").append(e(l.letterNo())).append("</title><style>")
                .append("body{font-family:Arial,Helvetica,sans-serif;font-size:14px;color:#111;background:#f3f4f6;margin:0;padding:16px}")
                .append(".p{background:#fff;max-width:800px;margin:0 auto;padding:28px;border:1px solid #d1d5db;border-radius:6px}")
                .append("h1{font-size:19px;margin:6px 0 14px;text-align:center}table{width:100%;border-collapse:collapse;margin:10px 0}")
                .append("td,th{border:1px solid #9ca3af;padding:5px 7px;vertical-align:top}th{background:#f3f4f6}.r{text-align:right}")
                .append(".x{background:#fee2e2;border:1px solid #b91c1c;color:#7f1d1d;padding:8px 10px;margin:10px 0}")
                .append(".ok{background:#dcfce7;border:1px solid #15803d;color:#14532d;padding:8px 10px;margin:10px 0}")
                .append("fieldset{border:1px solid #9ca3af;border-radius:4px;margin-top:16px}label{display:block;margin:8px 0 3px}")
                .append("input[type=text],textarea{width:100%;box-sizing:border-box;padding:6px;font:inherit}")
                .append("button{margin-top:12px;padding:8px 18px;background:#0038a8;color:#fff;border:0;border-radius:4px;font:inherit}")
                .append("@media print{body{background:#fff;padding:0}.p{border:none}.np{display:none}}</style></head><body><div class=\"p\">");
        sb.append("<div style=\"text-align:center\"><b>PHILIPPINE CHARITY SWEEPSTAKES OFFICE</b><br>Accounting Department</div>");
        sb.append("<h1>").append(l.secondRequest() ? "SECOND REQUEST · " : "").append("Confirmation of balance</h1>");
        sb.append("<p>Letter no. <b>").append(e(l.letterNo())).append("</b>, dated ").append(e(l.letterDate())).append("</p>");
        sb.append("<p><b>").append(e(l.supplierName())).append("</b> (supplier no. ").append(e(l.supplierCode())).append(")</p>");
        sb.append("<p>In connection with the audit of our accounts, may we request you to confirm the balance of our account with you as of <b>")
                .append(e(l.asOf())).append("</b>, which according to our books is <b>PHP ").append(e(l.balance())).append("</b>")
                .append(l.items().isEmpty() ? "." : ", made up of the following:").append("</p>");
        if (!l.items().isEmpty() || l.hasDifference()) {
            // the same open items, total and difference as the printed letter
            sb.append("<table><tr><th>Document</th><th>Date</th><th>Due</th><th>Particulars</th><th>Amount</th></tr>");
            for (var i : l.items()) {
                sb.append("<tr><td>").append(i.kind().equals("VOUCHER") ? "Disbursement voucher " : "Invoice ").append(e(i.docNo())).append("</td><td>")
                        .append(e(DocumentFormat.date(i.date()))).append("</td><td>").append(i.dueDate() == null ? "" : e(DocumentFormat.date(i.dueDate())))
                        .append("</td><td>").append(e(i.particulars())).append("</td><td class=\"r\">").append(e(DocumentFormat.amount(i.amount())))
                        .append("</td></tr>");
            }
            sb.append("<tr><th colspan=\"4\" class=\"r\">Total open items</th><th class=\"r\">").append(e(l.openItemsTotal())).append("</th></tr>");
            if (l.hasDifference()) {
                sb.append("<tr><td colspan=\"4\">Other entries in our books (reconciling difference)</td><td class=\"r\">").append(e(l.difference()))
                        .append("</td></tr>");
            }
            sb.append("<tr><th colspan=\"4\" class=\"r\">Balance per our books</th><th class=\"r\">").append(e(l.balance())).append("</th></tr></table>");
        }
        sb.append("<p>").append(e(l.replyInstructions())).append("</p>");
        sb.append("<p>This is not a request for payment.</p>");
        if ("REPLIED".equals(l.status())) {
            sb.append("<div class=\"ok\">Thank you. Your reply (").append("AGREED".equals(l.replyResult()) ? "the balance agrees" : "the balance differs")
                    .append(") was received on ").append(e(l.repliedAt())).append(".</div>");
        } else if ("CANCELLED".equals(l.status())) {
            sb.append("<div class=\"x\">This letter was withdrawn by PCSO; no reply is needed.</div>");
        } else {
            if (error != null) {
                sb.append("<div class=\"x\">").append(e(error)).append("</div>");
            }
            var f = form == null ? null : form;
            var result = f == null || f.getFirst("result") == null ? "" : f.getFirst("result");
            sb.append("<form method=\"post\" class=\"np\"><fieldset><legend><b>Your reply</b></legend>")
                    .append("<label><input type=\"radio\" name=\"result\" value=\"AGREED\"").append("AGREED".equals(result) ? " checked" : "")
                    .append("> The balance of PHP ").append(e(l.balance())).append(" agrees with our records</label>")
                    .append("<label><input type=\"radio\" name=\"result\" value=\"DISPUTED\"").append("DISPUTED".equals(result) ? " checked" : "")
                    .append("> The balance does not agree; per our records it is:</label>")
                    .append("<label for=\"balance\">Balance per your records (PHP)</label><input type=\"text\" id=\"balance\" name=\"balance\" value=\"")
                    .append(e(f == null ? null : f.getFirst("balance"))).append("\">")
                    .append("<label for=\"explanation\">Explanation of the difference (e.g. invoices or payments not in our balance)</label>")
                    .append("<textarea id=\"explanation\" name=\"explanation\" rows=\"4\" maxlength=\"2000\">").append(e(f == null ? null : f.getFirst("explanation")))
                    .append("</textarea><label for=\"reference\">Your reference, e.g. statement of account no. (optional)</label>")
                    .append("<input type=\"text\" id=\"reference\" name=\"reference\" maxlength=\"200\" value=\"").append(e(f == null ? null : f.getFirst("reference")))
                    .append("\"><label for=\"name\">Name and position of the person replying</label>")
                    .append("<input type=\"text\" id=\"name\" name=\"name\" maxlength=\"200\" value=\"").append(e(f == null ? null : f.getFirst("name")))
                    .append("\"><button type=\"submit\">Send reply</button></fieldset></form>");
        }
        sb.append("<p class=\"np\" style=\"font-size:12px;color:#374151\">Keep this link to yourself: whoever has it can open this letter and reply. "
                + "To print, use your browser's Print (Ctrl+P).</p></div></body></html>");
        return sb.toString();
    }

    static String notFound() {
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>Not found</title></head><body style=\"font-family:Arial,sans-serif;padding:32px\">"
                + "<h1 style=\"font-size:20px\">This link does not open a letter</h1><p>Check that the whole link was copied, or ask the PCSO Accounting "
                + "Department to send it again.</p></body></html>";
    }

    private static String e(Object v) {
        if (v == null) {
            return "";
        }
        return String.valueOf(v).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
