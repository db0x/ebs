package de.db0x.ebs.wallbox;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Slf4j
@RequiredArgsConstructor
public class WallboxController {

    private final WallboxService wallboxService;

    @PostMapping("/wallbox/start")
    public ResponseEntity<Void> startCharging() {
        try {
            wallboxService.startCharging();
            return ResponseEntity.ok().build();
        } catch (Exception e) {
            log.warn("⚡ failed to start charging", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @PostMapping("/wallbox/stop")
    public ResponseEntity<Void> stopCharging() {
        try {
            wallboxService.stopCharging();
            return ResponseEntity.ok().build();
        } catch (Exception e) {
            log.warn("⚡ failed to stop charging", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }
}
