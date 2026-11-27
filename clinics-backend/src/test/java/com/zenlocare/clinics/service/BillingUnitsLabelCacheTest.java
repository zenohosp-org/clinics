package com.zenlocare.clinics.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Unit labels are cached per instance for a few minutes only, so every instance converges on a rename. */
class BillingUnitsLabelCacheTest {

    @Test
    @SuppressWarnings("unchecked")
    void labelIsReloadedAfterTheTtl() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), any(UUID.class)))
                .thenReturn(List.of(new BillingUnits.UnitLabel("Laboratory", true)))
                .thenReturn(List.of(new BillingUnits.UnitLabel("Diagnostics", true)));
        AtomicLong now = new AtomicLong(0);
        BillingUnits units = new BillingUnits(jdbc, now::get);
        UUID unit = UUID.randomUUID();

        assertEquals("Laboratory", units.label(unit).name());
        now.set(BillingUnits.LABEL_TTL.toNanos() - 1);
        assertEquals("Laboratory", units.label(unit).name());
        verify(jdbc, times(1)).query(anyString(), any(RowMapper.class), any(UUID.class));

        now.set(BillingUnits.LABEL_TTL.toNanos());
        assertEquals("Diagnostics", units.label(unit).name());
        verify(jdbc, times(2)).query(anyString(), any(RowMapper.class), any(UUID.class));

        assertNull(units.label(null));
    }
}
