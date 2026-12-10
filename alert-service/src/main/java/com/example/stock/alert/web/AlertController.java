package com.example.stock.alert.web;

import com.example.stock.alert.entity.NotificationRecord;
import com.example.stock.alert.entity.PriceAlert;
import com.example.stock.alert.service.AlertService;
import com.example.stock.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

/** 价格提醒。用户 ID 由网关根据 JWT 写入 X-User-Id */
@Validated
@RestController
@RequestMapping("/api/alerts")
@RequiredArgsConstructor
public class AlertController {

    private static final String USER = "X-User-Id";
    private final AlertService service;

    public record CreateRequest(@NotBlank String symbol, @NotBlank String direction,
                                @NotNull @DecimalMin("0.0001") @DecimalMax("1000000") BigDecimal targetPrice) {
    }

    @PostMapping
    public ApiResponse<PriceAlert> create(@RequestHeader(USER) @Positive long userId,
                                          @Valid @RequestBody CreateRequest req) {
        return ApiResponse.ok(service.create(userId, req.symbol(), req.direction(), req.targetPrice()));
    }

    @GetMapping
    public ApiResponse<List<PriceAlert>> list(@RequestHeader(USER) @Positive long userId) {
        return ApiResponse.ok(service.list(userId));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> cancel(@RequestHeader(USER) @Positive long userId, @PathVariable long id) {
        service.cancel(userId, id);
        return ApiResponse.ok(null);
    }

    @GetMapping("/notifications")
    public ApiResponse<List<NotificationRecord>> notifications(@RequestHeader(USER) @Positive long userId) {
        return ApiResponse.ok(service.notifications(userId));
    }
}
