package ph.gov.pcso.fas.organization.internal;

import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.imports.UploadCodeList;

/** The funds and the offices (org units) as the codes upload templates accept (TOR 9.3). */
@Configuration(proxyBeanMethods = false)
class OrgUploadCodeLists {

    @Bean
    UploadCodeList fundUploadCodes(JdbcClient jdbc) {
        return new UploadCodeList() {
            @Override
            public Set<String> columns() {
                return Set.of("fund_code", "fund", "excess_fund");
            }

            @Override
            public String name() {
                return "Funds";
            }

            @Override
            public List<Code> codes() {
                return jdbc.sql("SELECT code, name FROM org.fund WHERE active = 1 ORDER BY code").query((rs, n) -> new Code(rs.getString(1), rs.getString(2)))
                        .list();
            }
        };
    }

    @Bean
    UploadCodeList officeUploadCodes(JdbcClient jdbc) {
        return new UploadCodeList() {
            @Override
            public Set<String> columns() {
                return Set.of("org_unit_code", "office", "office_code", "branch_code", "parent_code");
            }

            @Override
            public String name() {
                return "Offices and org units";
            }

            @Override
            public List<Code> codes() {
                return jdbc.sql("SELECT code, name FROM org.v_unit_current ORDER BY code").query((rs, n) -> new Code(rs.getString(1), rs.getString(2)))
                        .list();
            }
        };
    }
}
