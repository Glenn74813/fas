package ph.gov.pcso.fas;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;

/**
 * Builds the complete application context without a database: Hibernate boots on the SQL Server dialect with JDBC
 * metadata access switched off, and the pool never connects. This catches bean wiring errors (cycles, missing
 * beans), entity mapping errors and invalid JPQL in repository queries on machines without Docker. It is not a
 * substitute for the SQL Server integration tests: no SQL is executed.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:sqlserver://127.0.0.1:1;databaseName=none;encrypt=false",
        "spring.datasource.username=none",
        "spring.datasource.password=none",
        "spring.datasource.hikari.initialization-fail-timeout=-1",
        "spring.datasource.hikari.connection-timeout=250",
        "spring.flyway.enabled=false",
        "spring.jpa.database-platform=org.hibernate.dialect.SQLServerDialect",
        "spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false",
        "spring.jpa.properties.hibernate.temp.use_jdbc_metadata_defaults=false",
})
@Tag("MP-4.2-02")
class ApplicationWiringTest {

    @Autowired
    ApplicationContext ctx;

    @Test
    void contextStartsAndPublishedApisAreWired() {
        assertThat(ctx.getBean(WorkflowApi.class)).isNotNull();
        assertThat(ctx.getBean(NotificationApi.class)).isNotNull();
        assertThat(ctx.getBean(AttachmentApi.class)).isNotNull();
        assertThat(ctx.getBeansOfType(ImportType.class)).isNotEmpty();
    }
}
