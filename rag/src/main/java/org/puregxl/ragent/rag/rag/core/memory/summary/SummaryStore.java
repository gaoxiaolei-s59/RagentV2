package org.puregxl.ragent.rag.rag.core.memory.summary;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.PageDTO;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.puregxl.ragent.rag.conversation.dto.response.ChatTurnResponse;
import org.puregxl.ragent.rag.conversation.entity.ChatTurn;
import org.puregxl.ragent.rag.conversation.entity.Conversation;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.mapper.ChatTurnMapper;
import org.puregxl.ragent.rag.conversation.mapper.ConversationMapper;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.core.memory.ShortTermMemoryService;
import org.puregxl.ragent.rag.rag.core.memory.entity.ConversationSummary;
import org.puregxl.ragent.rag.rag.core.memory.mapper.ConversationSummaryMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** 读取一致的问答快照。调用模型时不持有数据库事务或会话行锁。 */
@Repository
@RequiredArgsConstructor
public class SummaryStore {

    private final ConversationMapper conversations;
    private final ChatTurnMapper turns;
    private final ConversationSummaryMapper summaries;
    private final ShortTermMemoryService shortTerm;

    public ConversationSummary find(ConversationKey key) {
        return summaries.selectOne(Wrappers.<ConversationSummary>lambdaQuery()
                .eq(ConversationSummary::getConversationId, key.getConversationId())
                .eq(ConversationSummary::getOwnerId, key.getOwnerId()));
    }

    /** 只压缩已退出短期窗口的轮次。遇到尚在生成的早期问题时停止，避免越过它推进游标。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Batch pending(ConversationKey key, int limit) {
        Conversation conversation = conversations.selectOne(Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getId, key.getConversationId())
                .eq(Conversation::getOwnerId, key.getOwnerId()));
        if (conversation == null) {
            return null;
        }
        long next = conversation.getLastSeq() + 1;
        List<ChatTurnResponse> window = shortTerm.window(key, next);
        long boundary = window.isEmpty() ? next : window.get(0).getSequence();
        if (boundary <= 1) {
            return null;
        }
        ConversationSummary previous = find(key);
        long covered = previous == null ? 0 : previous.getLastSeq();
        if (boundary <= covered + 1) {
            return null;
        }
        LambdaQueryWrapper<ChatTurn> query = Wrappers.<ChatTurn>lambdaQuery()
                .eq(ChatTurn::getConversationId, key.getConversationId())
                .gt(ChatTurn::getSeq, covered).lt(ChatTurn::getSeq, boundary)
                .and(q -> q.eq(ChatTurn::getStatus, ChatTurnStatus.GENERATING)
                        .or(completed -> completed.eq(ChatTurn::getStatus, ChatTurnStatus.COMPLETED)
                                .ne(ChatTurn::getAnswer, "")))
                .orderByAsc(ChatTurn::getSeq);
        List<ChatTurn> ready = new ArrayList<>();
        for (ChatTurn turn : turns.selectList(new PageDTO<>(1, limit, false), query)) {
            if (turn.getStatus() == ChatTurnStatus.GENERATING) {
                break;
            }
            ready.add(turn);
        }
        return ready.isEmpty() ? null : new Batch(key, previous, ready);
    }

    /** 两个后台任务可能基于同一份摘要生成，只有版本仍然匹配的结果可以写入。 */
    public boolean save(Batch batch, String text) {
        ChatTurn last = batch.getTurns().get(batch.getTurns().size() - 1);
        ConversationKey key = batch.getKey();
        ConversationSummary row = new ConversationSummary();
        row.setConversationId(key.getConversationId());
        row.setOwnerId(key.getOwnerId());
        row.setLastSeq(last.getSeq());
        row.setLastTaskId(last.getTaskId());
        row.setSummary(text);
        row.setUpdatedAt(Instant.now());
        if (batch.getPrevious() == null) {
            try {
                return summaries.insert(row) == 1;
            } catch (DuplicateKeyException alreadyCreated) {
                return false;
            }
        }
        return summaries.update(row, Wrappers.<ConversationSummary>lambdaUpdate()
                .eq(ConversationSummary::getConversationId, key.getConversationId())
                .eq(ConversationSummary::getOwnerId, key.getOwnerId())
                .eq(ConversationSummary::getLastSeq, batch.getPrevious().getLastSeq())
                .eq(ConversationSummary::getLastTaskId, batch.getPrevious().getLastTaskId())) == 1;
    }

    /** 上一版摘要和本次新增的完整问答，按提问顺序排列。 */
    @Value
    public static class Batch {
        ConversationKey key;
        ConversationSummary previous;
        List<ChatTurn> turns;
    }
}
