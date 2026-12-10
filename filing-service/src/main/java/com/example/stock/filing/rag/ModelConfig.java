package com.example.stock.filing.rag;

import com.example.stock.filing.config.FilingProperties;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.ollama.OllamaChatModel;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import dev.langchain4j.model.ollama.OllamaStreamingChatModel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * LangChain4j 模型。代码只依赖 ChatModel / EmbeddingModel 接口，换成云端模型只改这里。
 * <p>
 * 线程数（num_thread 10）写在 R730 上的派生模型 stock-bge-m3 / stock-qwen 的 Modelfile 里：
 * R730 是两路 CPU，默认线程数跨两个 NUMA 节点，实测向量化慢 8 倍；LangChain4j 的向量模型接口不能按请求传这个参数。
 */
@Configuration
public class ModelConfig {

    /** 建索引用：一批 16 块，超时长 */
    @Bean
    public OllamaEmbeddingModel indexEmbeddingModel(FilingProperties props) {
        FilingProperties.Rag rag = props.rag();
        return OllamaEmbeddingModel.builder().baseUrl(rag.ollamaBaseUrl()).modelName(rag.embeddingModel())
                .timeout(rag.indexEmbedTimeout()).maxRetries(1).build();
    }

    /** 问答用：只有一句话，超时短，超时就降级为关键词检索；不重试 */
    @Bean
    public OllamaEmbeddingModel queryEmbeddingModel(FilingProperties props) {
        FilingProperties.Rag rag = props.rag();
        return OllamaEmbeddingModel.builder().baseUrl(rag.ollamaBaseUrl()).modelName(rag.embeddingModel())
                .timeout(rag.queryEmbedTimeout()).maxRetries(0).build();
    }

    /** think(false)：qwen3 默认先输出思考过程，CPU 上每个 token 都很贵，问答不需要 */
    @Bean
    public ChatModel chatModel(FilingProperties props) {
        FilingProperties.Rag rag = props.rag();
        return OllamaChatModel.builder().baseUrl(rag.ollamaBaseUrl()).modelName(rag.chatModel())
                .timeout(rag.chatTimeout()).think(false).temperature(0.1).maxRetries(0).build();
    }

    @Bean
    public StreamingChatModel streamingChatModel(FilingProperties props) {
        FilingProperties.Rag rag = props.rag();
        return OllamaStreamingChatModel.builder().baseUrl(rag.ollamaBaseUrl()).modelName(rag.chatModel())
                .timeout(rag.chatTimeout()).think(false).temperature(0.1).build();
    }

    /**
     * 查询改写用的模型：同一个大模型，但要求输出 JSON、温度 0、超时短。
     * 不注册成 ChatModel bean（否则 RagService 注入 ChatModel 时有两个候选），包在 QueryRewriter 里。
     * 开关 rag.rewrite-enabled 在 HybridRetriever 里判断。
     */
    @Bean
    public QueryRewriter queryRewriter(FilingProperties props) {
        FilingProperties.Rag rag = props.rag();
        ChatModel model = OllamaChatModel.builder().baseUrl(rag.ollamaBaseUrl()).modelName(rag.chatModel())
                .timeout(rag.rewriteTimeout()).think(false).temperature(0.0)
                .responseFormat(ResponseFormat.JSON).maxRetries(0).build();
        return new QueryRewriter(model);
    }

    @Bean
    public EmbeddingService embeddingService(@Qualifier("indexEmbeddingModel") OllamaEmbeddingModel index,
                                             @Qualifier("queryEmbeddingModel") OllamaEmbeddingModel query,
                                             FilingProperties props) {
        return new EmbeddingService(index, query, props.rag());
    }
}
