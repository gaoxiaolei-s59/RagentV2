package org.puregxl.ragent.agent;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.Model;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AgentRegistryTest {

    @Test
    void startsWithoutModelOrAgentDefinitions() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(AgentRegistry.class)) {
            AgentRegistry registry = context.getBean(AgentRegistry.class);
            assertThat(registry.names()).isEmpty();
            assertThatThrownBy(() -> registry.create("missing"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("missing");
        }
    }

    @Test
    void rejectsAmbiguousNamesBeforeCreatingAgents() {
        AgentDefinition definition = definition("assistant", mock(Model.class));
        assertThatThrownBy(() -> new AgentRegistry(List.of(definition, definition)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("assistant");
        assertThatThrownBy(() -> new AgentRegistry(List.of(definition(" ", mock(Model.class)))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void springDiscoversDefinitionAndCreatesIndependentAgents() {
        // 使用真实 AgentScope 推理循环，仅替换模型传输，测试无需密钥或外网。
        Model model = mock(Model.class);
        when(model.getModelName()).thenReturn("local-test");
        when(model.stream(any(), any(), any())).thenReturn(Flux.just(ChatResponse.builder()
                .id("reply-1").content(List.of(TextBlock.builder().text("测试成功").build()))
                .finishReason("stop").build()));
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(AgentDefinition.class, () -> definition("assistant", model));
            context.register(AgentRegistry.class);
            context.refresh();
            AgentRegistry registry = context.getBean(AgentRegistry.class);
            assertThat(registry.names()).containsExactly("assistant");
            verifyNoInteractions(model);
            try (ReActAgent first = registry.create("assistant"); ReActAgent second = registry.create("assistant")) {
                assertThat(first).isNotSameAs(second);
                assertThat(first.getName()).isEqualTo("assistant");
                Msg reply = first.call("你好").block(Duration.ofSeconds(10));
                assertThat(reply).isNotNull();
                assertThat(reply.getTextContent()).isEqualTo("测试成功");
            }
        }
    }

    private static AgentDefinition definition(String name, Model model) {
        return new AgentDefinition() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public void configure(ReActAgent.Builder builder) {
                builder.model(model).sysPrompt("用中文回答。").maxIters(2);
            }
        };
    }
}
