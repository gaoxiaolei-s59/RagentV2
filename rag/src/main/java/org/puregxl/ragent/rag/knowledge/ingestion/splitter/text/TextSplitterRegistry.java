package org.puregxl.ragent.rag.knowledge.ingestion.splitter.text;

import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 所有格式共用一份文本算法映射。AUTO 的超长结构和 TABLE 的超长行都使用递归切分。 */
@Component
public class TextSplitterRegistry {
    private final Map<SplitStrategy, TextSplitter> algorithms;

    public TextSplitterRegistry(List<TextSplitter> algorithms) {
        this.algorithms = algorithms.stream().collect(Collectors.toUnmodifiableMap(
                TextSplitter::strategy, Function.identity()));
    }

    public TextSplitter resolve(SplitStrategy strategy) {
        SplitStrategy mode = switch (strategy) {
            case AUTO, TABLE -> SplitStrategy.RECURSIVE;
            case FIXED_SIZE, RECURSIVE -> strategy;
        };
        TextSplitter algorithm = algorithms.get(mode);
        if (algorithm == null) {
            throw new IllegalStateException("未注册文本切块算法 " + mode);
        }
        return algorithm;
    }
}
