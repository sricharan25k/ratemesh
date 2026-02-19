package com.ratemesh;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class TestController {

    @GetMapping("/api/orders")
    public Map<String, String> orders() {
        return Map.of("status", "ok", "endpoint", "/api/orders");
    }

    @GetMapping("/api/search")
    public Map<String, String> search() {
        return Map.of("status", "ok", "endpoint", "/api/search");
    }
}
