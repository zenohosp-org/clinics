package com.zenlocare.clinics.shared;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Wires the suite-wide shared pieces (canonical copies in ~/.zenohosp/shared/) as beans. */
@Configuration
public class SharedConfig {

    @Bean
    public DocumentNumbers documentNumbers(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        return new DocumentNumbers(jdbcTemplate, transactionManager);
    }
}
