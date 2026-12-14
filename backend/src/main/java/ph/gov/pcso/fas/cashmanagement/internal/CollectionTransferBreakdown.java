package ph.gov.pcso.fas.cashmanagement.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.cashmanagement.SalesCollectionTransfers;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Breakdown of the fund transfers of collections (TOR 10.1.15): what the Head Office main account and each branch's
 * collecting account received, and how it went on to the Operating, Charity and Prize Fund current accounts.
 * <ul>
 * <li>Collections from sales: the agents' remittances as distributed to the funds by the approved ratios of each game
 * (receivables, TOR 25.1.5), set beside the legal shares of the net receipts (setting {@code fr.fund-utilization}:
 * RA 1169 Sec. 6 as amended by BP 42, Prize 55%, Charity 30%, Operating 15%), and their transfers to each fund's
 * account (TOR 25.1.7).</li>
 * <li>Other collections: the deposits into the account, and the approved transfers out of it to other accounts.</li>
 * </ul>
 * Per source and destination it reconciles what was collected or allocated with what was transferred, what waits for
 * approval and what remains to be transferred (all collections up to the end of the period), naming the destination
 * account a remaining amount should go to.
 */
@Service
class CollectionTransferBreakdown {

    static final String SHARES_KEY = "fr.fund-utilization";
    /** RA 1169 Sec. 6 as amended by BP 42, when no setting is approved. */
    static final Map<String, BigDecimal> DEFAULT_SHARES = defaults();

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final ReportingDimensions dimensions;
    private final OrgDirectory org;
    private final ConfigLookup config;
    private final ObjectProvider<SalesCollectionTransfers> sales;
    private final PostingApi posting;
    private final ObjectMapper json = new ObjectMapper();

    CollectionTransferBreakdown(JdbcClient jdbc, AccessGuard access, ReportingDimensions dimensions, OrgDirectory org, ConfigLookup config,
            ObjectProvider<SalesCollectionTransfers> sales, PostingApi posting) {
        this.jdbc = jdbc;
        this.access = access;
        this.dimensions = dimensions;
        this.org = org;
        this.config = config;
        this.sales = sales;
        this.posting = posting;
    }

    private static Map<String, BigDecimal> defaults() {
        var m = new LinkedHashMap<String, BigDecimal>();
        m.put("PRIZE", new BigDecimal("0.55"));
        m.put("CHARITY", new BigDecimal("0.30"));
        m.put("OPERATING", new BigDecimal("0.15"));
        return m;
    }

    /**
     * One destination fund of one source account. {@code kind} SALES or OTHER. {@code legalShare}: the fund's share under
     * the setting and {@code legalAmount} that share of the sales collections (sales only). {@code collected}: allocated
     * to the fund (sales) or deposited (other) in the period. {@code transferred} and {@code pending}: transfers dated in
     * the period, posted or awaiting approval. {@code remaining}: everything collected for the fund up to the end of the
     * period less everything transferred or awaiting approval up to then.
     */
    record TransferLine(String sourceAccount, String sourceOffice, String kind, String fundCode, BigDecimal legalShare, BigDecimal legalAmount,
            BigDecimal collected, BigDecimal transferred, BigDecimal pending, BigDecimal remaining, String destinationAccounts, String suggestedAccount) {
    }

    /** A transfer document (fund transfer or transfer of allocated collections) behind the figures. */
    record TransferDoc(UUID id, String kind, LocalDate date, String reference, String sourceAccount, String destinationAccount, String fundCode,
            BigDecimal amount, String status, String journalNo) {
    }

    record TransferSource(String account, String bankName, String fundCode, String office, BigDecimal salesCollected, BigDecimal otherCollected,
            BigDecimal transferred, BigDecimal pending, BigDecimal remaining, List<TransferLine> lines) {
    }

    record Breakdown(LocalDate from, LocalDate to, String basis, Map<String, BigDecimal> legalShares, List<TransferSource> sources, List<TransferDoc> transfers,
            BigDecimal salesCollected, BigDecimal otherCollected, BigDecimal transferred, BigDecimal pending, BigDecimal remaining, boolean salesIncluded,
            String coverage, List<ph.gov.pcso.fas.cashmanagement.GameFundRatios.GameRatio> gameRatios) {
    }

    /** The approved split of each game's sales among the funds (revenue allocation rules), the ratios sales collections are allocated by. */
    private ObjectProvider<ph.gov.pcso.fas.cashmanagement.GameFundRatios> gameRatios;

    @org.springframework.beans.factory.annotation.Autowired
    void gameRatios(ObjectProvider<ph.gov.pcso.fas.cashmanagement.GameFundRatios> gameRatios) {
        this.gameRatios = gameRatios;
    }

    private record Bank(long id, String code, String bankName, String fund, long orgUnitId, String type, boolean active) {
    }

    /**
     * The breakdown for the period; {@code sourceAccount} (a bank account code) limits it to one collecting account, and the
     * reporting dimension to the collecting accounts of the offices under a unit (TOR 1.2).
     */
    @Transactional(readOnly = true)
    public Breakdown breakdown(LocalDate from, LocalDate to, String sourceAccount, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CollectionService.REPORT);
        CashRecords.range(from, to);
        var by = dimensions.filter(dimension, to);
        var banks = new LinkedHashMap<Long, Bank>();
        jdbc.sql("SELECT id, code, bank_name, fund_code, org_unit_id, account_type, status FROM cash.bank_account ORDER BY code")
                .query((rs, n) -> new Bank(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getString(6),
                        "ACTIVE".equals(rs.getString(7)))).list().forEach(b -> banks.put(b.id(), b));
        var shares = shares(to);
        var epoch = LocalDate.of(2000, 1, 1);
        // sales: allocations and transfers in the period, and all of both up to its end for what remains
        var salesApi = sales.getIfAvailable();
        var allocPeriod = salesApi == null ? List.<SalesCollectionTransfers.Allocation>of() : salesApi.allocated(from, to);
        var allocToDate = salesApi == null ? List.<SalesCollectionTransfers.Allocation>of() : salesApi.allocated(epoch, to);
        var salesTransfers = salesApi == null ? List.<SalesCollectionTransfers.Transfer>of() : salesApi.transfers(epoch, to);
        // other collections: deposits, and transfers out of collecting accounts
        var deposits = jdbc.sql("""
                SELECT bank_account_id, deposit_date, total_amount FROM cash.deposit WHERE deposit_date <= :to""").param("to", to)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, LocalDate.class), rs.getBigDecimal(3)}).list();
        var fundTransfers = jdbc.sql("""
                SELECT public_id, from_account_id, to_account_id, transfer_date, reference, amount, status, journal_id FROM cash.fund_transfer
                WHERE status IN ('PENDING_APPROVAL', 'POSTED') AND transfer_date <= :to ORDER BY transfer_date, id""").param("to", to)
                .query((rs, n) -> new Object[] {UUID.fromString(rs.getString(1)), rs.getLong(2), rs.getLong(3), rs.getObject(4, LocalDate.class),
                        rs.getString(5), rs.getBigDecimal(6), rs.getString(7), rs.getString(8) == null ? null : UUID.fromString(rs.getString(8))}).list();

        // key: source account id | kind | fund
        var acc = new TreeMap<String, BigDecimal[]>(); // 0 collected (period), 1 transferred (period), 2 pending (period), 3 collected to date, 4 transferred+pending to date
        var destinations = new HashMap<String, java.util.TreeSet<String>>();
        java.util.function.BiFunction<String, Integer, BigDecimal[]> slot = (k, i) -> acc.computeIfAbsent(k, x -> new BigDecimal[] {BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
        java.util.function.Function<Long, Boolean> wanted = id -> {
            var b = banks.get(id);
            return b != null && (sourceAccount == null || sourceAccount.isBlank() || b.code().equalsIgnoreCase(sourceAccount.trim()))
                    && by.includes(b.orgUnitId()) && visible.allows(b.orgUnitId(), b.fund()); // collecting accounts of the user's offices (Inc 164)
        };
        for (var a : allocPeriod) {
            if (wanted.apply(a.collectingAccountId())) {
                add(slot.apply(key(a.collectingAccountId(), "SALES", a.fundCode()), 0), 0, a.amount());
            }
        }
        for (var a : allocToDate) {
            if (wanted.apply(a.collectingAccountId())) {
                add(slot.apply(key(a.collectingAccountId(), "SALES", a.fundCode()), 0), 3, a.amount());
            }
        }
        var docs = new ArrayList<TransferDoc>();
        var journals = new ArrayList<UUID>();
        for (var t : salesTransfers) {
            if (!wanted.apply(t.collectingAccountId())) {
                continue;
            }
            var k = key(t.collectingAccountId(), "SALES", t.fundCode());
            var s = slot.apply(k, 0);
            add(s, 4, t.amount());
            var dest = banks.get(t.fundAccountId());
            destinations.computeIfAbsent(k, x -> new java.util.TreeSet<>()).add(dest == null ? "?" : dest.code());
            if (!t.date().isBefore(from)) {
                add(s, "POSTED".equals(t.status()) ? 1 : 2, t.amount());
                docs.add(new TransferDoc(t.id(), "SALES", t.date(), t.reference(), banks.get(t.collectingAccountId()).code(), dest == null ? "?" : dest.code(),
                        t.fundCode(), t.amount(), "POSTED".equals(t.status()) ? "POSTED" : "PENDING_APPROVAL", t.journalId() == null ? null : t.journalId().toString()));
                if (t.journalId() != null) {
                    journals.add(t.journalId());
                }
            }
        }
        for (var d : deposits) {
            var bank = (Long) d[0];
            if (!wanted.apply(bank)) {
                continue;
            }
            var s = slot.apply(key(bank, "OTHER", banks.get(bank).fund()), 0);
            add(s, 3, (BigDecimal) d[2]);
            if (!((LocalDate) d[1]).isBefore(from)) {
                add(s, 0, (BigDecimal) d[2]);
            }
        }
        for (var t : fundTransfers) {
            var src = (Long) t[1];
            if (!wanted.apply(src)) {
                continue;
            }
            var dest = banks.get((Long) t[2]);
            // a transfer out of a collecting account carries the collections of the account's fund to the destination fund
            var k = key(src, "OTHER", dest.fund());
            var s = slot.apply(k, 0);
            add(s, 4, (BigDecimal) t[5]);
            destinations.computeIfAbsent(k, x -> new java.util.TreeSet<>()).add(dest.code());
            if (!((LocalDate) t[3]).isBefore(from)) {
                add(s, "POSTED".equals(t[6]) ? 1 : 2, (BigDecimal) t[5]);
                docs.add(new TransferDoc((UUID) t[0], "OTHER", (LocalDate) t[3], (String) t[4], banks.get(src).code(), dest.code(), dest.fund(),
                        (BigDecimal) t[5], (String) t[6], t[7] == null ? null : t[7].toString()));
                if (t[7] != null) {
                    journals.add((UUID) t[7]);
                }
            }
        }
        // what was deposited into the account stays in its own fund unless transferred: the other collections of the
        // account's fund are reduced by every transfer out to other funds
        var adjusted = new TreeMap<String, BigDecimal[]>(acc);
        for (var e : acc.entrySet()) {
            var parts = e.getKey().split("\\|");
            var bank = banks.get(Long.parseLong(parts[0]));
            if ("OTHER".equals(parts[1]) && !parts[2].equals(bank.fund())) {
                var own = adjusted.computeIfAbsent(parts[0] + "|OTHER|" + bank.fund(), x -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, BigDecimal.ZERO});
                // the money moved to another fund was collected for that fund: shown as collected there, out of the own fund
                e.getValue()[0] = e.getValue()[1].add(e.getValue()[2]);
                e.getValue()[3] = e.getValue()[4];
                own[0] = own[0].subtract(e.getValue()[0]);
                own[3] = own[3].subtract(e.getValue()[3]);
            }
        }
        var journalNos = new HashMap<String, String>();
        if (!journals.isEmpty()) {
            posting.posted(journals).forEach((id, p) -> journalNos.put(id.toString(), p.journalNo()));
        }
        var shownDocs = docs.stream().map(d -> new TransferDoc(d.id(), d.kind(), d.date(), d.reference(), d.sourceAccount(), d.destinationAccount(),
                d.fundCode(), d.amount(), d.status(), d.journalNo() == null ? null : journalNos.get(d.journalNo())))
                .sorted(Comparator.comparing(TransferDoc::date).thenComparing(TransferDoc::sourceAccount)).toList();

        var perSource = new LinkedHashMap<Long, List<TransferLine>>();
        var salesTotalBySource = new HashMap<Long, BigDecimal>();
        adjusted.forEach((k, v) -> {
            var parts = k.split("\\|");
            if ("SALES".equals(parts[1])) {
                salesTotalBySource.merge(Long.parseLong(parts[0]), v[0], BigDecimal::add);
            }
        });
        adjusted.forEach((k, v) -> {
            var parts = k.split("\\|");
            var bankId = Long.parseLong(parts[0]);
            var bank = banks.get(bankId);
            var kind = parts[1];
            var fund = parts[2];
            if (v[0].signum() == 0 && v[1].signum() == 0 && v[2].signum() == 0 && v[3].subtract(v[4]).signum() == 0) {
                return;
            }
            BigDecimal share = null;
            BigDecimal legal = null;
            if ("SALES".equals(kind)) {
                share = shares.getOrDefault(fund, BigDecimal.ZERO);
                legal = salesTotalBySource.getOrDefault(bankId, BigDecimal.ZERO).multiply(share).setScale(2, RoundingMode.HALF_UP);
            }
            var remaining = v[3].subtract(v[4]);
            var dests = destinations.get(k);
            var suggested = remaining.signum() > 0 && !fund.equals(bank.fund()) || "SALES".equals(kind) && remaining.signum() > 0
                    ? suggest(banks, bank, fund) : null;
            perSource.computeIfAbsent(bankId, x -> new ArrayList<>()).add(new TransferLine(bank.code(), office(bank.orgUnitId()), kind, fund, share, legal, v[0],
                    v[1], v[2], remaining, dests == null ? "" : String.join(", ", dests), suggested));
        });
        var sources = new ArrayList<TransferSource>();
        perSource.forEach((id, lines) -> {
            var b = banks.get(id);
            lines.sort(Comparator.comparing(TransferLine::kind).reversed().thenComparing(l -> fundOrder(shares, l.fundCode())));
            sources.add(new TransferSource(b.code(), b.bankName(), b.fund(), office(b.orgUnitId()),
                    sum(lines.stream().filter(l -> "SALES".equals(l.kind())).toList(), TransferLine::collected),
                    sum(lines.stream().filter(l -> "OTHER".equals(l.kind())).toList(), TransferLine::collected),
                    sum(lines, TransferLine::transferred), sum(lines, TransferLine::pending), sum(lines, TransferLine::remaining), lines));
        });
        var basis = basis(to);
        return new Breakdown(from, to, basis, shares, sources, shownDocs, sum(sources, TransferSource::salesCollected), sum(sources, TransferSource::otherCollected),
                sum(sources, TransferSource::transferred), sum(sources, TransferSource::pending), sum(sources, TransferSource::remaining), salesApi != null, by.label(),
                gameRatios == null || gameRatios.getIfAvailable() == null ? List.of() : gameRatios.getIfAvailable().ratios(to));
    }

    private static int fundOrder(Map<String, BigDecimal> shares, String fund) {
        var i = new ArrayList<>(shares.keySet()).indexOf(fund);
        return i < 0 ? 99 : i;
    }

    /** The fund's current account a remaining amount goes to: of the same office as the source if it has one, else any. */
    private static String suggest(Map<Long, Bank> banks, Bank source, String fund) {
        return banks.values().stream().filter(b -> b.active() && b.id() != source.id() && b.fund().equals(fund) && "CURRENT".equals(b.type()))
                .sorted(Comparator.comparing((Bank b) -> b.orgUnitId() == source.orgUnitId() ? 0 : 1).thenComparing(Bank::code))
                .map(Bank::code).findFirst().orElse(null);
    }

    private String office(long unitId) {
        return org.unit(unitId).map(u -> u.name()).orElse("");
    }

    /** The legal shares of the funds in force at {@code date}: the approved {@value #SHARES_KEY}, else the charter's. */
    Map<String, BigDecimal> shares(LocalDate date) {
        var v = config.effective(SHARES_KEY, date);
        if (v.isEmpty()) {
            return DEFAULT_SHARES;
        }
        try {
            var node = json.readTree(v.get().value());
            var out = new LinkedHashMap<String, BigDecimal>();
            for (JsonNode f : node.path("funds")) {
                out.put(f.path("fund").asText().trim().toUpperCase(Locale.ROOT), new BigDecimal(f.path("legalShare").asText()));
            }
            return out.isEmpty() ? DEFAULT_SHARES : out;
        } catch (Exception e) {
            return DEFAULT_SHARES;
        }
    }

    private String basis(LocalDate date) {
        return config.effective(SHARES_KEY, date).map(v -> {
            try {
                return json.readTree(v.value()).path("basis").asText("");
            } catch (Exception e) {
                return "";
            }
        }).filter(s -> !s.isBlank()).orElse("RA 1169 Sec. 6 as amended by BP 42: Prize Fund 55%, Charity Fund 30%, operating expenses 15% of the net receipts");
    }

    private static String key(long bank, String kind, String fund) {
        return bank + "|" + kind + "|" + fund;
    }

    private static void add(BigDecimal[] s, int i, BigDecimal v) {
        s[i] = s[i].add(v);
    }

    private static <T> BigDecimal sum(List<T> rows, java.util.function.Function<T, BigDecimal> f) {
        return rows.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
