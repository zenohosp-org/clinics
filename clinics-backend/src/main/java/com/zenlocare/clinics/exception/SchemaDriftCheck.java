package com.zenlocare.clinics.exception;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Proves, against the LIVE database, that every JPA entity's table and mapped columns exist.
 *
 * <p>Production boots with {@code ddl-auto=none}: Flyway owns the schema, and boot-time {@code validate} was
 * dropped because its catalog queries could exceed the statement timeout on a busy shared database. CI proves
 * entities and migrations agree, but for an app whose Flyway baselines a pre-existing schema, CI cannot see a
 * column that exists in the entity and was never added to production. That is how People ran for weeks with
 * {@code users.last_working_date} missing and every user lookup failing.
 *
 * <p>This closes that gap without touching the boot path: once the application is ready, a background thread
 * runs one zero-row query per entity ({@code select e from X e where 1 = 0}). Hibernate renders every mapped
 * column of the entity's table(s), including join-column foreign keys and joined-inheritance tables, so a
 * missing table or column fails that query. Each failure is logged at ERROR with the stable marker
 * {@code SCHEMA DRIFT}, which the deploy check greps for. Health stays UP on purpose: one unmapped column must
 * not take every instance out of a load balancer. Not covered: {@code @ElementCollection} and join tables.
 *
 * <p>ONE implementation for every ZenoHosp backend (canonical copy: ~/.zenohosp/shared/schema-drift/).
 */
@Component
public class SchemaDriftCheck {

    private static final Logger log = LoggerFactory.getLogger(SchemaDriftCheck.class);

    private final EntityManagerFactory entityManagerFactory;
    private final boolean enabled;

    public SchemaDriftCheck(EntityManagerFactory entityManagerFactory,
                            @Value("${zenohosp.schema-drift-check.enabled:true}") boolean enabled) {
        this.entityManagerFactory = entityManagerFactory;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void checkInBackground() {
        if (!enabled) {
            return;
        }
        Thread worker = new Thread(this::checkAndLog, "schema-drift-check");
        worker.setDaemon(true);
        worker.start();
    }

    void checkAndLog() {
        List<String> problems = problems();
        if (problems.isEmpty()) {
            log.info("Schema check: all {} entities match the database", entityManagerFactory.getMetamodel().getEntities().size());
        } else {
            problems.forEach(problem -> log.error("SCHEMA DRIFT: {}", problem));
        }
    }

    /** One line per entity whose table or columns do not match the database; empty when all match. */
    public List<String> problems() {
        List<EntityType<?>> entities = new ArrayList<>(entityManagerFactory.getMetamodel().getEntities());
        entities.sort(Comparator.comparing(EntityType::getName));
        List<String> problems = new ArrayList<>();
        for (EntityType<?> entity : entities) {
            EntityManager em = entityManagerFactory.createEntityManager();
            try {
                em.createQuery("select e from " + entity.getName() + " e where 1 = 0")
                        .setHint("jakarta.persistence.query.timeout", 30_000)
                        .getResultList();
            } catch (RuntimeException e) {
                problems.add(entity.getName() + ": " + rootMessage(e));
            } finally {
                em.close();
            }
        }
        return problems;
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }
}
