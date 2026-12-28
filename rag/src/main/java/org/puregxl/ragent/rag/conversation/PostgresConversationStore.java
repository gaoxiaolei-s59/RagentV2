package org.puregxl.ragent.rag.conversation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.PageDTO;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.rag.conversation.dto.request.ConversationPageRequest;
import org.puregxl.ragent.rag.conversation.dto.response.ChatTurnResponse;
import org.puregxl.ragent.rag.conversation.dto.response.ConversationPageResponse;
import org.puregxl.ragent.rag.conversation.dto.response.ConversationResponse;
import org.puregxl.ragent.rag.conversation.entity.ChatTurn;
import org.puregxl.ragent.rag.conversation.entity.Conversation;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.mapper.ChatTurnMapper;
import org.puregxl.ragent.rag.conversation.mapper.ConversationMapper;
import org.puregxl.ragent.rag.conversation.model.ChatCitation;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * 会话和轮次共用短事务，模型调用始终在事务外执行。
 */
@Repository
@Profile("pgsql")
public class PostgresConversationStore implements ConversationStore {

    private final ConversationMapper conversations;
    private final ChatTurnMapper turns;
    private final TransactionTemplate insertTransaction;

    public PostgresConversationStore(ConversationMapper conversations, ChatTurnMapper turns,
                                     PlatformTransactionManager transactionManager) {
        this.conversations = conversations;
        this.turns = turns;
        // 并发首问遇到唯一键冲突时，只回滚插入操作，保留外层分配轮次的事务。
        this.insertTransaction = new TransactionTemplate(transactionManager);
        this.insertTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    @Override
    public void create(ConversationKey key, String title) {
        if (!tryCreate(key, title, 0)) {
            throw ConversationStore.unavailable();
        }
    }

    private boolean tryCreate(ConversationKey key, String title, long lastSeq) {
        Conversation conversation = new Conversation();
        conversation.setId(key.getConversationId());
        conversation.setOwnerId(key.getOwnerId());
        conversation.setTitle(title);
        conversation.setLastSeq(lastSeq);
        try {
            insertTransaction.executeWithoutResult(tx -> conversations.insert(conversation));
            return true;
        } catch (DuplicateKeyException conflict) {
            return false;
        }
    }

    @Override
    public ConversationPageResponse<ConversationResponse> list(String ownerId, ConversationPageRequest paging) {
        LambdaQueryWrapper<Conversation> query = Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getOwnerId, ownerId)
                .orderByDesc(Conversation::getUpdatedAt)
                .orderByAsc(Conversation::getId);
        PageDTO<Conversation> page = conversations.selectPage(
                new PageDTO<>(paging.getPageNum(), paging.getPageSize()), query);
        List<ConversationResponse> records = page.getRecords().stream()
                .map(row -> new ConversationResponse(row.getId(), row.getTitle(), row.getUpdatedAt())).toList();
        return new ConversationPageResponse<>(paging.getPageNum(), paging.getPageSize(), page.getTotal(), records);
    }

    @Override
    public void rename(ConversationKey key, String title) {
        if (conversations.update(touch(key).set(Conversation::getTitle, title)) == 0) {
            throw ConversationStore.unavailable();
        }
    }

    @Override
    public void delete(ConversationKey key) {
        if (conversations.delete(owned(key)) == 0) {
            throw ConversationStore.unavailable();
        }
    }

    // 归属检查和轮次读取共享快照，防止两次查询之间会话被删除并由其他用户复用 ID。
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ConversationPageResponse<ChatTurnResponse> history(ConversationKey key, ConversationPageRequest paging) {
        if (!conversations.exists(owned(key))) {
            throw ConversationStore.unavailable();
        }
        PageDTO<ChatTurn> page = turns.selectPage(
                new PageDTO<>(paging.getPageNum(), paging.getPageSize()), newestFirst(key));
        return new ConversationPageResponse<>(paging.getPageNum(), paging.getPageSize(), page.getTotal(),
                page.getRecords().stream().map(PostgresConversationStore::historyTurn).toList());
    }

    @Override
    @Transactional
    public long begin(ConversationKey key, String taskId, String traceId, String question) {
        long sequence = nextSequence(key, question);
        ChatTurn turn = new ChatTurn();
        turn.setConversationId(key.getConversationId());
        turn.setSeq(sequence);
        turn.setTaskId(taskId);
        turn.setTraceId(traceId);
        turn.setQuestion(question);
        turns.insert(turn);
        return sequence;
    }

    private long nextSequence(ConversationKey key, String question) {
        // 更新成功后，行锁保留到本轮插入完成，读取的序号不会被并发请求改写。
        if (!increment(key)) {
            if (tryCreate(key, ConversationStore.initialTitle(question), 1)) {
                return 1;
            }
            // 另一请求先建了会话，仍须带 ownerId 重试，防止跨用户写入。
            if (!increment(key)) {
                throw ConversationStore.unavailable();
            }
        }
        return conversations.selectOne(owned(key).select(Conversation::getLastSeq)).getLastSeq();
    }

    private boolean increment(ConversationKey key) {
        return conversations.update(touch(key).setIncrBy(Conversation::getLastSeq, 1)) == 1;
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public boolean finish(ConversationKey key, String taskId, String answer, ChatTurnStatus status) {
        return finish(key, taskId, answer, status, null, List.of());
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public boolean finish(ConversationKey key, String taskId, String answer, ChatTurnStatus status,
                          Long knowledgeBaseId, List<ChatCitation> citations) {
        if (conversations.exists(owned(key))) {
            LambdaUpdateWrapper<ChatTurn> update = Wrappers.<ChatTurn>lambdaUpdate()
                    .eq(ChatTurn::getConversationId, key.getConversationId())
                    .eq(ChatTurn::getTaskId, taskId)
                    .eq(ChatTurn::getStatus, ChatTurnStatus.GENERATING)
                    .set(ChatTurn::getAnswer, answer)
                    .set(ChatTurn::getStatus, status);
            ChatTurn fields = new ChatTurn();
            fields.setKnowledgeBaseId(knowledgeBaseId);
            fields.setCitations(knowledgeBaseId == null ? null : citations);
            return turns.update(fields, update) == 1;
        }
        return false;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ChatTurnResponse> recent(ConversationKey key, long before, int limit) {
        if (limit <= 0 || !conversations.exists(owned(key))) {
            return List.of();
        }
        PageDTO<ChatTurn> window = new PageDTO<ChatTurn>(1, limit, false);
        LambdaQueryWrapper<ChatTurn> query = newestFirst(key)
                .lt(ChatTurn::getSeq, before)
                .eq(ChatTurn::getStatus, ChatTurnStatus.COMPLETED)
                .ne(ChatTurn::getAnswer, "");
        return turns.selectList(window, query).stream().map(PostgresConversationStore::toTurn).toList();
    }

    private static LambdaQueryWrapper<Conversation> owned(ConversationKey key) {
        return Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getId, key.getConversationId())
                .eq(Conversation::getOwnerId, key.getOwnerId());
    }

    private static LambdaUpdateWrapper<Conversation> touch(ConversationKey key) {
        return Wrappers.<Conversation>lambdaUpdate()
                .eq(Conversation::getId, key.getConversationId())
                .eq(Conversation::getOwnerId, key.getOwnerId())
                .set(Conversation::getUpdatedAt, Instant.now());
    }

    private static LambdaQueryWrapper<ChatTurn> newestFirst(ConversationKey key) {
        return Wrappers.<ChatTurn>lambdaQuery()
                .eq(ChatTurn::getConversationId, key.getConversationId())
                .orderByDesc(ChatTurn::getSeq);
    }

    /** 仅历史接口展开来源，短期记忆不带上轮的引用元数据。 */
    private static ChatTurnResponse historyTurn(ChatTurn row) {
        ChatTurnResponse turn = toTurn(row);
        if (row.getKnowledgeBaseId() == null || UserContext.getUserContext() == null
                || !"admin".equals(UserContext.getUserContext().getRole())) {
            return turn;
        }
        return turn.toBuilder().knowledgeBaseId(row.getKnowledgeBaseId().toString())
                .citations(row.getCitations()).build();
    }

    private static ChatTurnResponse toTurn(ChatTurn row) {
        return ChatTurnResponse.builder()
                .sequence(row.getSeq())
                .taskId(row.getTaskId())
                .traceId(row.getTraceId())
                .question(row.getQuestion())
                .answer(row.getAnswer())
                .status(row.getStatus())
                .createdAt(row.getCreatedAt())
                .build();
    }
}
