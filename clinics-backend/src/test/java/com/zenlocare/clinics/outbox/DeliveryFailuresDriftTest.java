package com.zenlocare.clinics.outbox;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** DeliveryFailures is shared by every ZenoHosp backend (identical apart from the package line); this keeps it so. */
class DeliveryFailuresDriftTest {

    /** SHA-256 of the canonical copy (~/.zenohosp/shared/delivery-failures/) with its package line removed. */
    private static final String CANONICAL_SHA256 = "1c8e6ea8b90961add301adec2ebc3e290af69aa69633247a23aeebe299e1da68";

    @Test
    void implementationMatchesTheCanonicalCopy() throws Exception {
        Path source = Path.of("src/main/java", DeliveryFailures.class.getPackageName().replace('.', '/'), "DeliveryFailures.java");
        String body = Files.readAllLines(source, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.startsWith("package "))
                .collect(Collectors.joining("\n"));
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
        assertEquals(CANONICAL_SHA256, actual,
                "DeliveryFailures differs from the canonical copy in ~/.zenohosp/shared/delivery-failures/ — change every app together");
    }
}
