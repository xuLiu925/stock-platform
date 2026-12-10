package com.example.stock.backtest.web;

import com.example.stock.backtest.service.BacktestService;
import com.example.stock.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 策略回测。提交后立即返回 202 和任务 ID，客户端轮询 GET /api/backtests/{id} 查看结果。
 */
@Validated
@RestController
@RequestMapping("/api/backtests")
@RequiredArgsConstructor
public class BacktestController {

    private static final String USER_HEADER = "X-User-Id";

    private final BacktestService backtestService;

    /** 新建任务返回 202；同一个 Idempotency-Key 重复提交返回 200 和原来的任务 */
    @PostMapping
    public ResponseEntity<ApiResponse<BacktestTaskVO>> submit(
            @RequestHeader(USER_HEADER) @Positive long userId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody @Valid BacktestRequest request) {
        BacktestService.Submitted s = backtestService.submit(userId, idempotencyKey, request);
        return ResponseEntity.status(s.created() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(ApiResponse.ok(s.task()));
    }

    @GetMapping("/{id}")
    public ApiResponse<BacktestTaskVO> get(@RequestHeader(USER_HEADER) @Positive long userId,
                                           @PathVariable long id,
                                           @RequestParam(defaultValue = "false") boolean curve) {
        return ApiResponse.ok(backtestService.get(userId, id, curve));
    }

    @GetMapping
    public ApiResponse<List<BacktestTaskVO>> recent(@RequestHeader(USER_HEADER) @Positive long userId,
                                                    @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(backtestService.recent(userId, limit));
    }

    @GetMapping("/strategies")
    public ApiResponse<List<Map<String, Object>>> strategies() {
        return ApiResponse.ok(backtestService.strategies());
    }
}
