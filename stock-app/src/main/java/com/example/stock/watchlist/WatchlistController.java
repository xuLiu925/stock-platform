package com.example.stock.watchlist;

import com.example.stock.common.ApiResponse;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 自选股。X-User-Id 是临时的用户标识（还没有登录系统），第 5 阶段由网关鉴权后注入。
 */
@Validated
@RestController
@RequestMapping("/api/watchlist")
@RequiredArgsConstructor
public class WatchlistController {

    private static final String USER_HEADER = "X-User-Id";

    private final WatchlistService watchlistService;

    @GetMapping
    public ApiResponse<List<WatchlistService.WatchItem>> list(@RequestHeader(USER_HEADER) @Positive long userId) {
        return ApiResponse.ok(watchlistService.list(userId));
    }

    @PostMapping("/{symbol}")
    public ApiResponse<Void> add(@RequestHeader(USER_HEADER) @Positive long userId, @PathVariable String symbol) {
        watchlistService.add(userId, symbol);
        return ApiResponse.ok(null);
    }

    @DeleteMapping("/{symbol}")
    public ApiResponse<Void> remove(@RequestHeader(USER_HEADER) @Positive long userId, @PathVariable String symbol) {
        watchlistService.remove(userId, symbol);
        return ApiResponse.ok(null);
    }
}
