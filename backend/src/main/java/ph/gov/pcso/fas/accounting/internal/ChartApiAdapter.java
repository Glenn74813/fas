package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;

@Component
class ChartApiAdapter implements ChartApi {

    private final AccountRepository accounts;
    private final AccountVersionRepository versions;
    private final FiscalYearRepository years;
    private final AccountingPeriodRepository periods;

    ChartApiAdapter(AccountRepository accounts, AccountVersionRepository versions, FiscalYearRepository years,
            AccountingPeriodRepository periods) {
        this.accounts = accounts;
        this.versions = versions;
        this.years = years;
        this.periods = periods;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PeriodRef> period(int yearNo, int periodNo) {
        return years.findByYearNo(yearNo).flatMap(y -> periods.findByFiscalYearIdOrderByPeriodNoAsc(y.getId()).stream()
                .filter(p -> p.getPeriodNo() == periodNo).findFirst()
                .map(p -> new PeriodRef(yearNo, periodNo, p.getName(), p.getKind().name(), p.getStartDate(), p.getEndDate(),
                        p.getStatus().name())));
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<AccountRef> chartOn(LocalDate date) {
        var effective = versions.findEffective(date);
        var parents = new HashMap<Long, Long>();
        effective.forEach(v -> parents.put(v.getAccountId(), v.getParentAccountId()));
        var byId = new HashMap<Long, Account>();
        accounts.findAllById(parents.keySet()).forEach(a -> byId.put(a.getId(), a));
        var out = new ArrayList<AccountRef>();
        for (var v : effective) {
            var a = byId.get(v.getAccountId());
            var chain = new ArrayList<Long>();
            Long cur = a.getId();
            while (cur != null && !chain.contains(cur) && chain.size() < 1_000) {
                chain.add(cur);
                cur = parents.get(cur);
            }
            out.add(new AccountRef(a.getId(), a.getCode(), v.getName(), a.getType().name(), v.isPostable(), v.isActive(),
                    v.isControlAccount(), chain));
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AccountRef> account(String code, LocalDate date) {
        return accounts.findByCode(ChartService.normalizeCode(code)).flatMap(a -> ref(a, date));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AccountRef> account(long id, LocalDate date) {
        return accounts.findById(id).flatMap(a -> ref(a, date));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> codeOf(long id) {
        return accounts.findById(id).map(Account::getCode);
    }

    private Optional<AccountRef> ref(Account a, LocalDate date) {
        return versions.findEffective(a.getId(), date).map(v -> {
            var parents = new HashMap<Long, Long>();
            versions.findEffective(date).forEach(x -> parents.put(x.getAccountId(), x.getParentAccountId()));
            var chain = new ArrayList<Long>();
            Long cur = a.getId();
            while (cur != null && !chain.contains(cur) && chain.size() < 1_000) {
                chain.add(cur);
                cur = parents.get(cur);
            }
            return new AccountRef(a.getId(), a.getCode(), v.getName(), a.getType().name(), v.isPostable(), v.isActive(),
                    v.isControlAccount(), chain);
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<FiscalYearRef> fiscalYearOf(LocalDate date) {
        return years.findContaining(date).map(y -> new FiscalYearRef(y.getYearNo(), y.getStartDate(), y.getEndDate()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<FiscalYearRef> fiscalYear(int yearNo) {
        return years.findByYearNo(yearNo).map(y -> new FiscalYearRef(y.getYearNo(), y.getStartDate(), y.getEndDate()));
    }
}
