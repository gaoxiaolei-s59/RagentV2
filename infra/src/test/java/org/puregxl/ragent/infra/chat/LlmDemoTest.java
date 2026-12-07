package org.puregxl.ragent.infra.chat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.framework.convention.ChatRequest;
import org.puregxl.ragent.infra.config.InfraConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 使用 framework 的请求对象，通过 infra 的 LLMService 调用本地 Ollama。
 * 只加载模型配置，不启动 Web、数据库、登录模块或 RocketMQ。
 *
 * <p>前置步骤：ollama serve；另一个终端执行 ollama pull qwen3:8b。</p>
 * <p>在项目根目录使用 JDK 17 执行：</p>
 * <pre>
 * mvn -pl infra -am test -Dtest=LlmDemoTest \
 *     -Dsurefire.failIfNoSpecifiedTests=false -Dllm.demo.enabled=true
 * </pre>
 * <p>可通过 -Dllm.demo.url=http://127.0.0.1:11434 和 -Dllm.demo.model=qwen3:8b 覆盖地址、模型。
 * model 是 Ollama 中已下载的模型名；local-demo 是项目内部的候选模型 ID。</p>
 */
@SpringJUnitConfig(InfraConfiguration.class)
@TestPropertySource(properties = {
        "ai.providers.ollama.url=${llm.demo.url:http://127.0.0.1:11434}",
        "ai.providers.ollama.endpoints.chat=/v1/chat/completions",
        "ai.chat.default-model=local-demo",
        "ai.chat.candidates[0].id=local-demo",
        "ai.chat.candidates[0].provider=ollama",
        "ai.chat.candidates[0].model=${llm.demo.model:qwen3:8b}"
})
@EnabledIfSystemProperty(named = "llm.demo.enabled", matches = "true")
@Timeout(60)
class LlmDemoTest {
    @Autowired
    private LLMService llmService;

    /** 最简单的调用：传入问题，等待完整回答。 */
    @Test
    void chatWithPrompt() {
        String answer = llmService.chat("/no_think 请用一句中文介绍你自己。");
        System.out.println("模型回答：" + answer);
        assertThat(answer).as("模型应返回非空回答").isNotBlank();
    }

    /** 使用 framework 请求对象设置角色、温度和回答长度。 */
    @Test
    void chatWithFrameworkRequest() {
        ChatRequest request = ChatRequest.builder()
                .messages(List.of(
                        ChatMessage.system("你是一名 Java 助手，请用简短的中文回答。"),
                        ChatMessage.user("/no_think 用一句话解释什么是依赖注入。")
                ))
                .temperature(0.2)
                .maxTokens(256)
                .build();

        // 不传 modelId 时使用 ai.chat.default-model；显式指定时传候选 ID local-demo。
        String answer = llmService.chat(request, "local-demo");
        System.out.println("模型回答：" + answer);
        assertThat(answer).as("模型应返回非空回答").isNotBlank();
    }
}
