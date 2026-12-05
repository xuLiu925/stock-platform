package com.example.stock.rank;

import com.example.stock.common.ApiResponse;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@Validated
@RestController
@RequestMapping("/api/rank")
@RequiredArgsConstructor
public class RankController {

    private final RankService rankService;

    /**
     * 例：GET /api/rank?metric=change&order=desc&limit=10（不传 date 表示最近一个交易日）
     */
    @GetMapping
    public ApiResponse<RankService.RankResult> rank(
            @RequestParam(defaultValue = "change") String metric,
            @RequestParam(defaultValue = "desc") String order,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        RankMetric m;
        try {
            m = RankMetric.valueOf(metric.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "metric 只能是 change 或 volume");
        }
        boolean desc = !"asc".equalsIgnoreCase(order);
        return ApiResponse.ok(rankService.top(m, desc, limit, date));
    }
}
