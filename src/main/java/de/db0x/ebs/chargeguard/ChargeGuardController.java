package de.db0x.ebs.chargeguard;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reading and setting the charge guard. Sits under /wallbox because that is
 * what it acts on; the POST is LAN-only like the other wallbox actions
 * (see LanOnlyInterceptor), since arming it can end a charge.
 */
@RestController
@Slf4j
@RequiredArgsConstructor
public class ChargeGuardController {

    private static final String PATH = "/wallbox/charge-guard";

    private final ChargeGuardService chargeGuardService;

    @GetMapping(PATH)
    public ChargeGuardSettings get() {
        return chargeGuardService.settings();
    }

    @PostMapping(PATH)
    public ResponseEntity<ChargeGuardSettings> set(@RequestBody ChargeGuardSettings settings) {
        try {
            return ResponseEntity.ok(chargeGuardService.update(settings));
        } catch (IllegalArgumentException e) {
            log.warn("🪫 rejected charge guard settings: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }
}
