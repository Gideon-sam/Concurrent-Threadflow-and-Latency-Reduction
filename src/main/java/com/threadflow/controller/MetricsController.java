package com.threadflow.controller;

import com.threadflow.dto.MetricsResponse;
import com.threadflow.service.ServerMetricsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/mock")
public class MetricsController {
    private final ServerMetricsService metrics;

    public MetricsController(ServerMetricsService metrics) {
        this.metrics = metrics;
    }

    @GetMapping("/metrics")
    public MetricsResponse metrics() {
        return metrics.snapshot();
    }
}
