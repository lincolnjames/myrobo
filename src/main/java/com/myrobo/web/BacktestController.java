package com.myrobo.web;

import com.myrobo.backtest.BacktestService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 과거 일봉으로 전략을 비교한다. 읽기 전용이라 DB에 쓰지 않고, 주문과도 무관하다.
 * 예: {@code GET /api/backtest?from=2019-01-02&to=2026-12-01&cash=10000}
 */
@RestController
@RequestMapping(value = "/api/backtest", produces = "application/json;charset=UTF-8")
public class BacktestController {

    private final BacktestService service;

    public BacktestController(BacktestService service) {
        this.service = service;
    }

    @GetMapping
    public BacktestService.View get(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) BigDecimal cash) {
        try {
            return service.run(from, to, cash);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }
}
