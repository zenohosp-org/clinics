package com.zenlocare.clinics.exception;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** SchemaDriftCheck is shared by every ZenoHosp backend (identical apart from the package line); this keeps it so. */
class SchemaDriftCheckDriftTest {

    /** SHA-256 of the canonical copy (~/.zenohosp/shared/schema-drift/) with its package line removed. */
    private static final String CANONICAL_SHA256 = "59648bf770e40103f8c5f2be999653d25c0546a30ef94a73a07d81504cb1a78a";

    @Test
    void implementationMatchesTheCanonicalCopy() throws Exception {
        Path source = Path.of("src/main/java", SchemaDriftCheck.class.getPackageName().replace('.', '/'), "SchemaDriftCheck.java");
        String body = Files.readAllLines(source, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.startsWith("package "))
                .collect(Collectors.joining("\n"));
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
        assertEquals(CANONICAL_SHA256, actual,
                "SchemaDriftCheck differs from the canonical copy in ~/.zenohosp/shared/schema-drift/ — change every app together");
    }
}
