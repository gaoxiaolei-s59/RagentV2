package org.puregxl.ragent.rag.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@Data
@ConfigurationProperties(prefix = "rag.default")
public class RagDefaultProperties {

    /**
     * SSE 全局超时时间（毫秒）
     * <p>
     * 兜底防止 SSE 连接泄漏，超时后自动关闭连接。默认 5 分钟
     */
    private Long sseTimeoutMs = 5 * 60 * 1000L;
}
