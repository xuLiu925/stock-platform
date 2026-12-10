package com.example.stock.filing.client;

import com.example.stock.filing.config.FilingProperties;
import com.example.stock.common.UpstreamException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

/** 通过 Python 采集服务访问 SEC EDGAR（限流在采集服务里：EDGAR 规定每秒不超过 10 次）。 */
@Component
public class SecCollectorClient {

    private final RestClient client;

    public SecCollectorClient(FilingProperties props, RestClient.Builder builder) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.collector().connectTimeout());
        // 10-K 正文几 MB，下载加解析可能要十几秒
        factory.setReadTimeout(props.filing().readTimeout());
        // Spring Boot 注入的 Builder 带观测配置，调用 SEC 采集接口会出现在链路里
        this.client = builder.baseUrl(props.collector().baseUrl()).requestFactory(factory).build();
    }

    public SecDtos.FilingList listFilings(String symbol, LocalDate since, List<String> forms) {
        return call("sec filings " + symbol, () -> client.get()
                .uri(b -> b.path("/v1/sec/filings").queryParam("symbol", symbol).queryParam("since", since)
                        .queryParam("forms", String.join(",", forms)).build())
                .retrieve().body(SecDtos.FilingList.class));
    }

    public SecDtos.FilingDocument document(String symbol, SecDtos.FilingMeta meta) {
        return call("sec document " + meta.accessionNo(), () -> client.get()
                .uri(b -> b.path("/v1/sec/document").queryParam("symbol", symbol)
                        .queryParam("accession", meta.accessionNo()).queryParam("document", meta.primaryDocument())
                        .queryParam("form", meta.form()).build())
                .retrieve().body(SecDtos.FilingDocument.class));
    }

    private static <T> T call(String what, Supplier<T> op) {
        try {
            T body = op.get();
            if (body == null) {
                throw new UpstreamException(what + ": empty body", true, false, null);
            }
            return body;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new UpstreamException(what + " " + status + ": " + e.getResponseBodyAsString(),
                    status == 429 || status >= 500, status == 429, e);
        } catch (ResourceAccessException e) {
            throw new UpstreamException(what + " io error: " + e.getMessage(), true, false, e);
        }
    }
}
