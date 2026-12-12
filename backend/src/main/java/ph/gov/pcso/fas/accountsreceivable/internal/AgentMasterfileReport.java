package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * Reports on the agents' master file by area, region and branch (TOR 19.6): per office, how many agents, how many are
 * active, their bonds and the bonds and agreements that have expired; and the master file itself as a CSV file with
 * every detail, filtered like the agents list.
 */
@Service
class AgentMasterfileReport {

    private final AgentService agents;
    private final AuditTrail audit;

    AgentMasterfileReport(AgentService agents, AuditTrail audit) {
        this.agents = agents;
        this.audit = audit;
    }

    record Group(String areaCode, String areaName, String regionCode, String regionName, String branchCode, String branchName, int agents,
            int active, int inactive, BigDecimal bondAmount, int bondsExpired, int agreementsExpired) {
    }

    record Summary(String level, List<Group> groups, int agents, int active, BigDecimal bondAmount, int bondsExpired, int agreementsExpired) {
    }

    @Transactional(readOnly = true)
    public Summary summary(String level, String area, String region, String branch) {
        var lv = level == null || level.isBlank() ? "BRANCH" : level.trim().toUpperCase(Locale.ROOT);
        if (!List.of("AREA", "REGION", "BRANCH").contains(lv)) {
            throw new Errors.RuleViolation("INVALID_LEVEL", "Level is AREA, REGION or BRANCH");
        }
        var list = agents.list(area, region, branch, null);
        var groups = new TreeMap<String, Object[]>();
        for (var a : list) {
            var regionPart = lv.equals("AREA") ? null : a.regionCode();
            var branchPart = lv.equals("BRANCH") ? a.branchCode() : null;
            var k = a.areaCode() + "|" + regionPart + "|" + branchPart;
            var g = groups.computeIfAbsent(k, x -> new Object[] {a.areaCode(), a.areaName(), regionPart, lv.equals("AREA") ? null : a.regionName(),
                branchPart, lv.equals("BRANCH") ? a.branchName() : null, 0, 0, BigDecimal.ZERO, 0, 0});
            g[6] = (int) g[6] + 1;
            g[7] = (int) g[7] + ("ACTIVE".equals(a.status()) ? 1 : 0);
            g[8] = ((BigDecimal) g[8]).add(a.bondAmount() == null ? BigDecimal.ZERO : a.bondAmount());
            g[9] = (int) g[9] + (a.bondExpired() ? 1 : 0);
            g[10] = (int) g[10] + (a.agreementExpired() ? 1 : 0);
        }
        var rows = groups.values().stream().map(g -> new Group((String) g[0], (String) g[1], (String) g[2], (String) g[3], (String) g[4], (String) g[5],
                (int) g[6], (int) g[7], (int) g[6] - (int) g[7], (BigDecimal) g[8], (int) g[9], (int) g[10])).toList();
        return new Summary(lv, rows, list.size(), rows.stream().mapToInt(Group::active).sum(),
                rows.stream().map(Group::bondAmount).reduce(BigDecimal.ZERO, BigDecimal::add), rows.stream().mapToInt(Group::bondsExpired).sum(),
                rows.stream().mapToInt(Group::agreementsExpired).sum());
    }

    /** The master file with every detail, as a CSV file (audited: it leaves the system). */
    @Transactional(readOnly = true)
    public byte[] csv(String area, String region, String branch, String q) {
        var list = agents.list(area, region, branch, q);
        var sb = new StringBuilder("Agency code,Agency name,Area,Region,Branch,Branch name,Agent type,Status,Bond type,Bond amount,Bond expiry,"
                + "Bond expired,Agreement expiry,Agreement expired,Insurance claims,Address,E-mail,Contact no.\n");
        for (var a : list) {
            sb.append(String.join(",", cell(a.agencyCode()), cell(a.agencyName()), cell(a.areaName()), cell(a.regionName()), cell(a.branchCode()),
                    cell(a.branchName()), cell(a.agentType()), cell(a.status()), cell(a.bondType()), money(a.bondAmount()), date(a.bondExpiry()),
                    a.bondExpired() ? "Yes" : "No", date(a.agreementExpiry()), a.agreementExpired() ? "Yes" : "No", money(a.insuranceClaimsAmount()),
                    cell(a.address()), cell(a.email()), cell(a.contactNo()))).append('\n');
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "agents", "AGENT_MASTERFILE_DOWNLOADED").object("AgentMasterfile", "agents")
                .after(Map.of("agents", list.size(), "area", String.valueOf(area), "region", String.valueOf(region), "branch", String.valueOf(branch)))
                .build());
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String money(BigDecimal v) {
        return v == null ? "" : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String date(java.time.LocalDate d) {
        return d == null ? "" : d.toString();
    }

    static String cell(String v) {
        if (v == null) {
            return "";
        }
        var s = !v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
        return s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
