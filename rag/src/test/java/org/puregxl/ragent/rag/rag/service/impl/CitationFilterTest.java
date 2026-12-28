package org.puregxl.ragent.rag.rag.service.impl;

import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.rag.conversation.model.ChatCitation;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CitationFilterTest {
    @Test
    void keepsValidReferencesAcrossDeltasAndPublishesEachOnlyOnce() {
        ChatCitation source = ChatCitation.from(1, new KnowledgeHit());
        CitationFilter filter = new CitationFilter(List.of(source));
        List<ChatCitation> events = new ArrayList<>();
        assertEquals("依据", filter.accept("依据[", events::add));
        assertEquals("", filter.accept("1", events::add));
        assertEquals("[1][1] [附录]", filter.accept("][1][2][0][01][999999999999] [附录][", events::add));
        assertEquals("[", filter.flush());
        assertEquals(List.of(source), events);
        assertEquals(events, filter.citations());
    }
}
