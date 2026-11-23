package ph.gov.pcso.fas.operations.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.security.SecurityEvents;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Registers the transaction log, the rate limiter and the idempotency filter right after Spring Security (so the user
 * is known); the transaction log wraps the others, so refused and replayed calls are logged too. Registered here rather than as components
 * so web slice tests do not pick them up.
 */
@Configuration(proxyBeanMethods = false)
class OperationsWebConfig {

    @Bean
    FilterRegistrationBean<TransactionLogFilter> transactionLogFilter(JdbcClient jdbc, BusinessClock clock) {
        var bean = new FilterRegistrationBean<>(new TransactionLogFilter(jdbc, clock));
        bean.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER + 10);
        return bean;
    }

    @Bean
    RateLimitFilter rateLimitFilter(BusinessClock clock, SecurityEvents security, ObjectMapper json,
            @Value("${fas.security.rate-limit.per-minute:600}") int perMinute,
            @Value("${fas.security.rate-limit.mutating-per-minute:120}") int mutatingPerMinute) {
        return new RateLimitFilter(clock, security, json, perMinute, mutatingPerMinute);
    }

    @Bean
    FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(RateLimitFilter filter) {
        var bean = new FilterRegistrationBean<>(filter);
        bean.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER + 20);
        return bean;
    }

    /** Inside the rate limiter: a replayed retry still counts against the limit. */
    @Bean
    FilterRegistrationBean<IdempotencyFilter> idempotencyFilter(JdbcClient jdbc, BusinessClock clock, ObjectMapper json) {
        var bean = new FilterRegistrationBean<>(new IdempotencyFilter(jdbc, clock, json));
        bean.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER + 30);
        return bean;
    }
}
