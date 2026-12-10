package com.example.stock.gateway;

import com.example.stock.common.ApiResponse;
import com.example.stock.common.ErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import reactor.core.publisher.Mono;

/** 网关自己返回的错误也用统一的 ApiResponse 格式，和后端服务一致 */
final class JsonErrors {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonErrors() {
    }

    static Mono<Void> write(ServerHttpResponse response, ErrorCode code, String message) {
        if (response.isCommitted()) {
            return Mono.empty();
        }
        response.setStatusCode(code.getHttpStatus());
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] body;
        try {
            body = MAPPER.writeValueAsBytes(ApiResponse.fail(code, message));
        } catch (JsonProcessingException e) {
            body = ("{\"code\":" + code.getCode() + "}").getBytes();
        }
        DataBuffer buffer = response.bufferFactory().wrap(body);
        return response.writeWith(Mono.just(buffer));
    }
}
