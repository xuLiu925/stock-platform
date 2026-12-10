package com.example.stock.collect;

import com.example.stock.common.ApiResponse;
import com.example.stock.collect.entity.CollectTaskLog;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/collect")
@RequiredArgsConstructor
public class CollectController {

    private final CollectService collectService;

    /** 历史回补，例：POST /api/collect/backfill?start=2015-01-01&symbols=AAPL,MSFT（不传 symbols 表示全部） */
    @PostMapping("/backfill")
    public ApiResponse<CollectService.BatchSubmitted> backfill(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(required = false) List<String> symbols) {
        return ApiResponse.ok(collectService.submitBackfill(start, symbols).info());
    }

    /** 每日增量更新 */
    @PostMapping("/daily")
    public ApiResponse<CollectService.BatchSubmitted> daily() {
        return ApiResponse.ok(collectService.submitDaily().info());
    }

    /** 查询某个批次每只股票的执行情况 */
    @GetMapping("/batches/{batchId}")
    public ApiResponse<List<CollectTaskLog>> batch(@PathVariable String batchId) {
        return ApiResponse.ok(collectService.listBatch(batchId));
    }
}
