package org.puregxl.ragent.rag.conversation;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.util.List;

/** 会话表分配轮次序号。事务只覆盖建会话和写入本轮，不跨越模型调用。 */
@Repository
@Profile("pgsql")
public class PostgresConversationStore implements ConversationStore {

    private static final RowMapper<Turn> TURN = (rs, row) -> new Turn(
            rs.getLong("seq"), rs.getString("task_id"), rs.getString("trace_id"),
            rs.getString("question"), rs.getString("answer"), Status.valueOf(rs.getString("status")),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public PostgresConversationStore(DataSource source) {
        this.jdbc = new JdbcTemplate(source);
    }

    @Override
    public void create(Key key, String title) {
        jdbc.update("INSERT INTO rag_conversation(id, owner_id, title) VALUES (?, ?, ?)",
                key.conversationId(), key.ownerId(), title);
    }

    @Override
    public Page<Session> list(String ownerId, Paging paging) {
        Long total = jdbc.queryForObject("SELECT count(*) FROM rag_conversation WHERE owner_id=?", Long.class, ownerId);
        List<Session> records = jdbc.query("""
                SELECT id, title, updated_at FROM rag_conversation WHERE owner_id=?
                ORDER BY updated_at DESC, id LIMIT ? OFFSET ?
                """, (rs, row) -> new Session(rs.getString("id"), rs.getString("title"),
                rs.getTimestamp("updated_at").toInstant()), ownerId, paging.pageSize(), paging.offset());
        return new Page<>(paging.pageNum(), paging.pageSize(), total, records);
    }

    @Override
    public void rename(Key key, String title) {
        int changed = jdbc.update("""
                UPDATE rag_conversation SET title=?, updated_at=clock_timestamp() WHERE id=? AND owner_id=?
                """, title, key.conversationId(), key.ownerId());
        if (changed == 0) {
            throw ConversationStore.unavailable();
        }
    }

    @Override
    public void delete(Key key) {
        if (jdbc.update("DELETE FROM rag_conversation WHERE id=? AND owner_id=?", key.conversationId(), key.ownerId()) == 0) {
            throw ConversationStore.unavailable();
        }
    }

    @Override
    public Page<Turn> history(Key key, Paging paging) {
        List<Long> counts = jdbc.queryForList("""
                SELECT count(t.seq) FROM rag_conversation c LEFT JOIN rag_chat_turn t ON c.id=t.conversation_id
                WHERE c.id=? AND c.owner_id=? GROUP BY c.id
                """, Long.class, key.conversationId(), key.ownerId());
        if (counts.isEmpty()) {
            throw ConversationStore.unavailable();
        }
        List<Turn> records = jdbc.query("""
                SELECT t.* FROM rag_chat_turn t JOIN rag_conversation c ON c.id=t.conversation_id
                WHERE c.id=? AND c.owner_id=? ORDER BY t.seq DESC LIMIT ? OFFSET ?
                """, TURN, key.conversationId(), key.ownerId(), paging.pageSize(), paging.offset());
        return new Page<>(paging.pageNum(), paging.pageSize(), counts.get(0), records);
    }

    @Override
    @Transactional
    public long begin(Key key, String taskId, String traceId, String question) {
        List<Long> sequences = jdbc.queryForList("""
                INSERT INTO rag_conversation(id, owner_id, title, last_seq) VALUES (?, ?, ?, 1)
                ON CONFLICT (id) DO UPDATE SET last_seq=rag_conversation.last_seq+1, updated_at=clock_timestamp()
                WHERE rag_conversation.owner_id=EXCLUDED.owner_id RETURNING last_seq
                """, Long.class, key.conversationId(), key.ownerId(), ConversationStore.initialTitle(question));
        if (sequences.isEmpty()) {
            throw ConversationStore.unavailable();
        }
        long sequence = sequences.get(0);
        jdbc.update("""
                INSERT INTO rag_chat_turn(conversation_id, seq, task_id, trace_id, question) VALUES (?, ?, ?, ?, ?)
                """, key.conversationId(), sequence, taskId, traceId, question);
        return sequence;
    }

    @Override
    public void finish(Key key, String taskId, String answer, Status status) {
        jdbc.update("""
                UPDATE rag_chat_turn t SET answer=?, status=? FROM rag_conversation c
                WHERE t.conversation_id=c.id AND c.id=? AND c.owner_id=? AND t.task_id=? AND t.status='GENERATING'
                """, answer, status.name(), key.conversationId(), key.ownerId(), taskId);
    }

    @Override
    public List<Turn> recent(Key key, long before, int limit) {
        return jdbc.query("""
                SELECT t.* FROM rag_chat_turn t JOIN rag_conversation c ON c.id=t.conversation_id
                WHERE c.id=? AND c.owner_id=? AND t.seq<? AND t.status='COMPLETED' AND t.answer<>''
                ORDER BY t.seq DESC LIMIT ?
                """, TURN, key.conversationId(), key.ownerId(), before, limit);
    }
}
