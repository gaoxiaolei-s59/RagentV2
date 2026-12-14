package org.puregxl.ragent.rag.conversation;

import org.puregxl.ragent.framework.exception.ClientException;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/** 无数据库的本地模式。限制缓存规模，正在生成的会话和轮次不参与淘汰。 */
@Repository
@Profile("!pgsql")
public class InMemoryConversationStore implements ConversationStore {
    private static final int MAX_SESSIONS = 500;
    private static final int MAX_TURNS = 200;
    private final Map<String, History> sessions = new HashMap<>();

    private static class History {
        final Key key;
        final NavigableMap<Long, Turn> turns = new TreeMap<>();
        Session session;
        long sequence;

        History(Key key, String title) {
            this.key = key;
            touch(title);
        }

        void touch(String title) {
            session = new Session(key.conversationId(), title, Instant.now());
        }

        boolean idle() {
            return turns.values().stream().noneMatch(t -> t.status() == Status.GENERATING);
        }
    }

    private History require(Key key) {
        History history = sessions.get(key.conversationId());
        if (history == null || !history.key.equals(key)) {
            throw ConversationStore.unavailable();
        }
        return history;
    }

    @Override
    public synchronized void create(Key key, String title) {
        if (sessions.containsKey(key.conversationId())) {
            throw ConversationStore.unavailable();
        }
        if (sessions.size() >= MAX_SESSIONS) {
            History oldest = sessions.values().stream().filter(History::idle)
                    .min(Comparator.comparing(h -> h.session.updatedAt()))
                    .orElseThrow(() -> new ClientException("当前会话过多，请稍后重试"));
            sessions.remove(oldest.key.conversationId());
        }
        sessions.put(key.conversationId(), new History(key, title));
    }

    @Override
    public synchronized Page<Session> list(String ownerId, Paging paging) {
        List<Session> owned = sessions.values().stream().filter(h -> h.key.ownerId().equals(ownerId))
                .map(h -> h.session)
                .sorted(Comparator.comparing(Session::updatedAt).reversed().thenComparing(Session::conversationId))
                .toList();
        return page(owned, paging);
    }

    @Override
    public synchronized void rename(Key key, String title) {
        require(key).touch(title);
    }

    @Override
    public synchronized void delete(Key key) {
        require(key);
        sessions.remove(key.conversationId());
    }

    @Override
    public synchronized Page<Turn> history(Key key, Paging paging) {
        return page(require(key).turns.descendingMap().values().stream().toList(), paging);
    }

    private <T> Page<T> page(List<T> rows, Paging paging) {
        return new Page<>(paging.pageNum(), paging.pageSize(), rows.size(),
                rows.stream().skip(paging.offset()).limit(paging.pageSize()).toList());
    }

    @Override
    public synchronized long begin(Key key, String taskId, String traceId, String question) {
        if (!sessions.containsKey(key.conversationId())) {
            create(key, ConversationStore.initialTitle(question));
        }
        History history = require(key);
        if (history.turns.size() >= MAX_TURNS) {
            Long oldest = history.turns.values().stream().filter(t -> t.status() != Status.GENERATING)
                    .map(Turn::sequence).findFirst().orElseThrow(() -> new ClientException("当前生成任务过多"));
            history.turns.remove(oldest);
        }
        long sequence = ++history.sequence;
        history.turns.put(sequence, new Turn(sequence, taskId, traceId, question, "", Status.GENERATING, Instant.now()));
        history.touch(history.session.title());
        return sequence;
    }

    @Override
    public synchronized void finish(Key key, String taskId, String answer, Status status) {
        History history = sessions.get(key.conversationId());
        if (history == null || !history.key.equals(key)) {
            return;
        }
        for (var entry : history.turns.descendingMap().entrySet()) {
            Turn turn = entry.getValue();
            if (turn.taskId().equals(taskId) && turn.status() == Status.GENERATING) {
                entry.setValue(new Turn(turn.sequence(), taskId, turn.traceId(), turn.question(),
                        answer, status, turn.createdAt()));
                return;
            }
        }
    }

    @Override
    public synchronized List<Turn> recent(Key key, long before, int limit) {
        return require(key).turns.headMap(before, false).descendingMap().values().stream()
                .filter(t -> t.status() == Status.COMPLETED && !t.answer().isEmpty())
                .limit(limit).toList();
    }
}
