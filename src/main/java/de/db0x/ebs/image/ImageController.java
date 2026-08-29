package de.db0x.ebs.image;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Slf4j
@RequiredArgsConstructor
public class ImageController {

    private final StatusImageService statusImageService;

    @GetMapping(value = "/image", produces = "image/svg+xml")
    public ResponseEntity<String> image() {
        try {
            return ResponseEntity
                    .ok()
                    .contentType(MediaType.valueOf("image/svg+xml"))
                    .body(statusImageService.render());
        } catch (Exception e) {
            log.warn("💀 failed to create status image", e);
            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("💀 error create status");
        }
    }
}
