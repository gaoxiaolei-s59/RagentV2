package org.puregxl.ragent.rag.conversation;

import org.puregxl.ragent.framework.exception.ClientException;

import java.time.Instant;
import java.util.List;

/** 存储以完整问答轮次为单位，避免并发时把不同请求的问答配在一起。 */
public interface ConversationStore {

    record Key(String ownerId, String conversationId) {
        public Key {
            if (conversationId == null || conversationId.isBlank() || conversationId.length() > 128) {
                throw new ClientException("会话 ID 不能为空且最多 128 个字符");
            }
        }
    }

    record Session(String conversationId, String title, Instant updatedAt) {}

    enum Status { GENERATING, COMPLETED, CANCELLED, FAILED, TIMEOUT }

    record Turn(long sequence, String taskId, String traceId, String question,
                String answer, Status status, Instant createdAt) {}

    record Page<T>(int pageNum, int pageSize, long total, List<T> records) {}

    record Paging(int pageNum, int pageSize) {
        public Paging {
            if (pageNum < 1 || pageSize < 1 || pageSize > 100) {
                throw new ClientException("页码必须大于 0，每页条数为 1 到 100");
            }
        }

        long offset() {
            return (long) (pageNum - 1) * pageSize;
        }
    }

    void create(Key key, String title);

    Page<Session> list(String ownerId, Paging paging);

    void rename(Key key, String title);

    void delete(Key key);

    Page<Turn> history(Key key, Paging paging);

    /** 首次提问自动建会话，返回该会话内单调递增的轮次序号。 */
    long begin(Key key, String taskId, String traceId, String question);

    void finish(Key key, String taskId, String answer, Status status);

    /** 只读取当前轮之前已完成且有正文的轮次，最新的在前。 */
    List<Turn> recent(Key key, long before, int limit);

    static ClientException unavailable() {
        return new ClientException("会话不存在或无权访问");
    }

    static String initialTitle(String question) {
        String title = question.strip();
        return title.substring(0, title.offsetByCodePoints(0, Math.min(32, title.codePointCount(0, title.length()))));
    }
}
