package org.puregxl.ragent.rag.rag.core.memory.profile;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.rag.rag.core.memory.entity.UserProfileEntry;
import org.puregxl.ragent.rag.rag.core.memory.mapper.UserProfileEntryMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** 按登录用户读写结构化画像，不需要向量检索。 */
@Service
@RequiredArgsConstructor
public class UserProfileService {

    private final UserProfileEntryMapper profiles;

    public Map<String, String> list(String userId) {
        var rows = profiles.selectList(Wrappers.<UserProfileEntry>lambdaQuery()
                .eq(UserProfileEntry::getUserId, userId)
                .isNotNull(UserProfileEntry::getMemoryValue)
                .orderByDesc(UserProfileEntry::getSourceTime)
                .orderByAsc(UserProfileEntry::getMemoryKey));
        Map<String, String> result = new LinkedHashMap<>();
        rows.forEach(row -> result.put(row.getMemoryKey(), row.getMemoryValue()));
        return result;
    }

    public boolean remember(String userId, ProfileCommand command, Instant requestedAt) {
        return write(userId, command.getKey(), command.getValue(), requestedAt);
    }

    public boolean forget(String userId, String key) {
        return write(userId, ProfileCommand.checkKey(key), null, Instant.now());
    }

    /** 更新带时间条件。并发首次写入由唯一索引裁决，冲突方再次比较来源时间。 */
    private boolean write(String userId, String key, String value, Instant requestedAt) {
        if (profiles.exists(Wrappers.<UserProfileEntry>lambdaQuery()
                .eq(UserProfileEntry::getUserId, userId).eq(UserProfileEntry::getMemoryKey, key))) {
            return update(userId, key, value, requestedAt);
        }
        var row = new UserProfileEntry();
        row.setUserId(userId);
        row.setMemoryKey(key);
        row.setMemoryValue(value);
        row.setSourceTime(requestedAt);
        try {
            return profiles.insert(row) == 1;
        } catch (DuplicateKeyException concurrentInsert) {
            return update(userId, key, value, requestedAt);
        }
    }

    private boolean update(String userId, String key, String value, Instant requestedAt) {
        return profiles.update(Wrappers.<UserProfileEntry>lambdaUpdate()
                .eq(UserProfileEntry::getUserId, userId)
                .eq(UserProfileEntry::getMemoryKey, key)
                .lt(UserProfileEntry::getSourceTime, requestedAt)
                .set(UserProfileEntry::getMemoryValue, value)
                .set(UserProfileEntry::getSourceTime, requestedAt)) == 1;
    }
}
