package com.zenlocare.clinics;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Boots the whole application against a real, throwaway Postgres. This is the gate that catches what unit
 * tests cannot: bean cycles, missing beans, bad wiring, and entity mappings Hibernate cannot build.
 *
 * <p>The schema is built by Hibernate ({@code create-drop}) because Flyway here adopts the deployed schema as
 * a baseline (V1 is only a marker, there is no CREATE TABLE), so the migrations cannot build a database from
 * nothing. Production therefore runs with {@code ddl-auto=none}; this test is where the entities are proven
 * to map.
 */
@SpringBootTest
@Testcontainers
class ClinicsApplicationTests {

	@Container
	static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(org.testcontainers.utility.DockerImageName
			.parse(System.getProperty("test.postgres.image", "postgres:17")).asCompatibleSubstituteFor("postgres"));

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
		registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
		registry.add("spring.flyway.enabled", () -> "false");
		// Tables only Flyway creates (shedlock, outbox, counters) are needed by the scheduled jobs at boot:
		// run copies of HMS's migration files (HMS owns this schema; Clinics has no Flyway) right after Hibernate builds the entity tables. This also proves they
		// apply cleanly on top of the entity schema.
		registry.add("spring.jpa.defer-datasource-initialization", () -> "true");
		registry.add("spring.sql.init.mode", () -> "always");
		// one statement per file: Spring's splitter cannot parse the $$ blocks; the driver runs multi-statement text
		registry.add("spring.sql.init.separator", () -> "^^^ END OF SCRIPT ^^^");
		registry.add("spring.sql.init.schema-locations", () ->
				"classpath:test-supabase-roles.sql,classpath:hms-schema/V14__shedlock.sql,classpath:hms-schema/V15_shared_tables.sql");
		registry.add("jwt.secret", () -> "test-secret-test-secret-test-secret-test-secret");
		registry.add("spring.security.oauth2.client.registration.directory.client-id", () -> "test");
		registry.add("spring.security.oauth2.client.registration.directory.client-secret", () -> "test");
		registry.add("frontend.url", () -> "http://localhost:5174");
		registry.add("spring.main.allow-bean-definition-overriding", () -> "false");
	}

	@Test
	void contextLoads() {
	}

	@org.springframework.beans.factory.annotation.Autowired
	com.zenlocare.clinics.exception.SchemaDriftCheck schemaDriftCheck;

	/** Every entity's table and columns exist in the schema this test built (SchemaDriftCheck does the same on the live DB). */
	@Test
	void everyEntityMatchesTheDatabase() {
		org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(), schemaDriftCheck.problems());
	}
}
