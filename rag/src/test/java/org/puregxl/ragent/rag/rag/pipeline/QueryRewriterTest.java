package org.puregxl.ragent.rag.rag.pipeline;

import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.framework.convention.ChatRequest;
import org.puregxl.ragent.infra.chat.LLMService;

import java.util.List;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class QueryRewriterTest {
    private final LLMService llm = mock(LLMService.class);
    private final QueryRewriter rewriter = new QueryRewriter(llm, true);
    private final List<ChatMessage> history = List.of(ChatMessage.user("介绍一下讨论室"));

    @Test
    void skipsFirstTurnAndDisabledRewrite() {
        assertEquals("问题", rewriter.rewrite(List.of(), "问题"));
        assertEquals("问题", new QueryRewriter(llm, false).rewrite(history, "问题"));
        verifyNoInteractions(llm);
    }

    @Test
    void fallsBackOnMalformedResultAndPreservesIdentifiers() {
        when(llm.chat(any(ChatRequest.class))).thenReturn("回答正文", "{\"query\":\"\"}",
                "{\"query\":\"" + "字".repeat(501) + "\"}", "{\"query\":\"讨论室开放时间\"}",
                "{\"query\":\"HJ-070 讨论室开放时间\"}", "{\"query\":\"HJ-07 讨论室开放时间\"}")
                .thenThrow(new IllegalStateException("模型超时"));
        String question = "HJ-07 呢？";
        for (int index = 0; index < 5; index++) {
            assertEquals(question, rewriter.rewrite(history, question));
        }
        assertEquals("HJ-07 讨论室开放时间", rewriter.rewrite(history, question));
        assertEquals(question, rewriter.rewrite(history, question));
    }

    @Test
    void cancellationMustNotTriggerFallback() {
        when(llm.chat(any(ChatRequest.class))).thenThrow(new CancellationException());
        assertThrows(CancellationException.class, () -> rewriter.rewrite(history, "它呢？"));
    }
}
