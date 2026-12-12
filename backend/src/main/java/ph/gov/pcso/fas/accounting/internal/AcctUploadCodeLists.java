package ph.gov.pcso.fas.accounting.internal;

import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.imports.UploadCodeList;

/** The active accounts and currencies as the codes upload templates accept (TOR 9.3). */
@Configuration(proxyBeanMethods = false)
class AcctUploadCodeLists {

    @Bean
    UploadCodeList accountUploadCodes(JdbcClient jdbc) {
        return new UploadCodeList() {
            @Override
            public Set<String> columns() {
                return Set.of("account_code");
            }

            @Override
            public String name() {
                return "Accounts (active)";
            }

            @Override
            public List<Code> codes() {
                return jdbc.sql("""
                        SELECT a.code, v.name FROM acct.account a
                        CROSS APPLY (SELECT TOP 1 x.name, x.active FROM acct.account_version x WHERE x.account_id = a.id ORDER BY x.valid_from DESC, x.id DESC) v
                        WHERE v.active = 1 ORDER BY a.code""").query((rs, n) -> new Code(rs.getString(1), rs.getString(2))).list();
            }
        };
    }

    @Bean
    UploadCodeList currencyUploadCodes(JdbcClient jdbc) {
        return new UploadCodeList() {
            @Override
            public Set<String> columns() {
                return Set.of("currency", "currency_code");
            }

            @Override
            public String name() {
                return "Currencies";
            }

            @Override
            public List<Code> codes() {
                return jdbc.sql("SELECT code, name FROM acct.currency WHERE active = 1 ORDER BY code").query((rs, n) -> new Code(rs.getString(1).trim(),
                        rs.getString(2))).list();
            }
        };
    }
}
