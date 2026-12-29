package com.deploylens;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VersionController {

    record Version(String name, String version) {}

    private final String version;

    VersionController(@Value("${app.version}") String version) {
        this.version = version;
    }

    @GetMapping("/api/version")
    Version version() {
        return new Version("deploylens", version);
    }
}
