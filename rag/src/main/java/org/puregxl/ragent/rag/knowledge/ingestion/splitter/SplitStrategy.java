package org.puregxl.ragent.rag.knowledge.ingestion.splitter;

import org.puregxl.ragent.framework.exception.ClientException;

import java.util.Set;

/** 预览请求和任务保存用户选择的模式。AUTO 的实际行为由文件结构决定。 */
public enum SplitStrategy {
    AUTO, FIXED_SIZE, RECURSIVE, TABLE;

    private static final Set<String> TABLE_TYPES = Set.of("xls", "xlsx", "csv");

    public static boolean isTable(String extension) {
        return TABLE_TYPES.contains(extension);
    }

    public static SplitStrategy resolve(String extension, SplitStrategy requested) {
        if (requested == TABLE && !isTable(extension)) {
            throw new ClientException("表格切片仅支持 Excel 和 CSV");
        }
        return requested == null ? AUTO : requested;
    }
}
