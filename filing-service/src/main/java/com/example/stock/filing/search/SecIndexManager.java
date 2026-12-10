package com.example.stock.filing.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.ReindexResponse;
import co.elastic.clients.elasticsearch.tasks.GetTasksResponse;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.filing.config.FilingProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Set;

/**
 * 索引和别名管理。
 * <p>
 * 业务代码只读写别名 sec_chunks，真实索引是 sec_chunks_v1、sec_chunks_v2……
 * 已有字段的分析器、类型不能原地修改，只能新建索引、把数据 reindex 过去，再原子地切换别名：
 * 切换是一次 _aliases 请求里的 remove + add，读请求不会看到“没有索引”的中间状态。
 */
@Slf4j
@Component
public class SecIndexManager {

    private final ElasticsearchClient es;
    private final String alias;
    private final int defaultVersion;

    public SecIndexManager(ElasticsearchClient es, FilingProperties props) {
        this.es = es;
        this.alias = props.filing().indexAlias();
        this.defaultVersion = props.filing().indexVersion();
    }

    public String alias() {
        return alias;
    }

    /** 启动时确保别名存在。ES 不可用不影响应用启动：搜索接口返回 503，其他功能照常。 */
    @EventListener(ApplicationReadyEvent.class)
    public void ensureIndex() {
        try {
            if (es.indices().existsAlias(e -> e.name(alias)).value()) {
                log.info("es alias {} -> {}", alias, currentIndices());
                return;
            }
            String index = indexName(defaultVersion);
            createIndex(index, defaultVersion, true);
            log.info("es index {} created with alias {}", index, alias);
        } catch (IOException | RuntimeException e) {
            log.warn("es not ready, search disabled until it recovers: {}", e.toString());
        }
    }

    public Set<String> currentIndices() throws IOException {
        return es.indices().getAlias(g -> g.name(alias)).result().keySet();
    }

    public record RebuildResult(String from, String to, long sourceDocs, long targetDocs, long elapsedMs) {
    }

    /**
     * 按新版本 mapping 重建索引并切换别名。
     * 步骤：建新索引（关闭刷新加快写入）→ 异步 _reindex 并轮询任务 → 恢复刷新 → 核对文档数 → 原子切换别名。
     * 旧索引保留，用于回滚；确认无误后手动删除。
     * 重建期间新写入的文档只进了旧索引，调用方要在切换后把这段时间索引过的公告再索引一次。
     */
    public RebuildResult rebuild(int toVersion) throws IOException, InterruptedException {
        long t0 = System.currentTimeMillis();
        Set<String> current = currentIndices();
        if (current.size() != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "别名应只指向一个索引，当前: " + current);
        }
        String from = current.iterator().next();
        String to = indexName(toVersion);
        if (from.equals(to)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "别名已经指向 " + to);
        }
        if (es.indices().exists(e -> e.index(to)).value()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "目标索引已存在，请先确认后删除: " + to);
        }
        createIndex(to, toVersion, false);
        es.indices().putSettings(p -> p.index(to).settings(s -> s.refreshInterval(t -> t.time("-1"))));

        ReindexResponse started = es.reindex(r -> r.source(s -> s.index(from)).dest(d -> d.index(to))
                .waitForCompletion(false));
        String taskId = started.task();
        log.info("reindex {} -> {} started, task {}", from, to, taskId);
        GetTasksResponse task;
        long deadline = System.currentTimeMillis() + Duration.ofMinutes(30).toMillis();
        do {
            Thread.sleep(2000);
            task = es.tasks().get(g -> g.taskId(taskId));
        } while (!task.completed() && System.currentTimeMillis() < deadline);
        if (!task.completed()) {
            throw new IllegalStateException("reindex task " + taskId + " not finished in 30 minutes");
        }
        if (task.error() != null) {
            throw new IllegalStateException("reindex failed: " + task.error().reason());
        }

        es.indices().putSettings(p -> p.index(to).settings(s -> s.refreshInterval(t -> t.time("1s"))));
        es.indices().refresh(r -> r.index(to));
        long src = es.count(c -> c.index(from)).count();
        long dst = es.count(c -> c.index(to)).count();
        if (dst < src) {
            throw new IllegalStateException("reindex incomplete: " + from + "=" + src + ", " + to + "=" + dst
                    + "; alias not switched");
        }
        es.indices().updateAliases(u -> u
                .actions(a -> a.remove(r -> r.index(from).alias(alias)))
                .actions(a -> a.add(ad -> ad.index(to).alias(alias).isWriteIndex(true))));
        long elapsed = System.currentTimeMillis() - t0;
        log.info("alias {} switched {} -> {} ({} docs, {} ms)", alias, from, to, dst, elapsed);
        return new RebuildResult(from, to, src, dst, elapsed);
    }

    private void createIndex(String index, int version, boolean withAlias) throws IOException {
        try (InputStream in = new ClassPathResource("es/sec_chunks_v" + version + ".json").getInputStream()) {
            es.indices().create(c -> {
                c.index(index).withJson(in);
                if (withAlias) {
                    c.aliases(alias, a -> a.isWriteIndex(true));
                }
                return c;
            });
        } catch (java.io.FileNotFoundException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "没有这个版本的 mapping: v" + version);
        }
    }

    private String indexName(int version) {
        return alias + "_v" + version;
    }
}
