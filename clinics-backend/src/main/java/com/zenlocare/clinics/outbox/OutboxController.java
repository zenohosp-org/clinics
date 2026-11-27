package com.zenlocare.clinics.outbox;

import com.zenlocare.clinics.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reconciliation view of the outbox: rows that failed or keep failing, and a way to requeue one. */
@RestController
@RequestMapping("/api/outbox")
@RequiredArgsConstructor
public class OutboxController {

    private final OutboxService outbox;

    @GetMapping("/stuck")
    @PreAuthorize("hasAnyRole('hospital_admin', 'super_admin')")
    public ResponseEntity<List<Map<String, Object>>> stuck(@AuthenticationPrincipal User user) {
        if (user == null || user.getHospital() == null) return ResponseEntity.ok(List.of());
        return ResponseEntity.ok(outbox.stuck(user.getHospital().getId()));
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize("hasAnyRole('hospital_admin', 'super_admin')")
    public ResponseEntity<Map<String, Object>> retry(@PathVariable UUID id, @AuthenticationPrincipal User user) {
        if (user == null || user.getHospital() == null) return ResponseEntity.notFound().build();
        int n = outbox.retry(user.getHospital().getId(), id);
        return n == 1 ? ResponseEntity.ok(Map.of("requeued", true)) : ResponseEntity.notFound().build();
    }
}
