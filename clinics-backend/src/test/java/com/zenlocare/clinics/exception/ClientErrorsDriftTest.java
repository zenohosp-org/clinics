package com.zenlocare.clinics.exception;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** ClientErrors is shared by every ZenoHosp backend (identical apart from the package line); this keeps it so. */
class ClientErrorsDriftTest {

    /** SHA-256 of the canonical copy (~/.zenohosp/shared/client-errors/) with its package line removed. */
    private static final String CANONICAL_SHA256 = "8d2daa46ad8bd3ed5c4088606ff9f3a15fa0ac94d608c57b34b9f52a0e3cb744";

    @Test
    void implementationMatchesTheCanonicalCopy() throws Exception {
        Path source = Path.of("src/main/java", ClientErrors.class.getPackageName().replace('.', '/'), "ClientErrors.java");
        String body = Files.readAllLines(source, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.startsWith("package "))
                .collect(Collectors.joining("\n"));
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
        assertEquals(CANONICAL_SHA256, actual,
                "ClientErrors differs from the canonical copy in ~/.zenohosp/shared/client-errors/ — change every app together");
    }
}
