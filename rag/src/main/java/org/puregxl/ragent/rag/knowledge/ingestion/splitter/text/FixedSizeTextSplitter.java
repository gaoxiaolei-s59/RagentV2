package org.puregxl.ragent.rag.knowledge.ingestion.splitter.text;

import org.puregxl.ragent.rag.knowledge.ingestion.model.SplitOptions;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/** 固定长度滑动窗口，同时为递归算法提供无分隔符时的最终切分方式。 */
@Component
public class FixedSizeTextSplitter implements TextSplitter {
    @Override
    public SplitStrategy strategy() {
        return SplitStrategy.FIXED_SIZE;
    }

    @Override
    public void split(String text, SplitOptions options, Consumer<String> output) {
        int[] chars = text.codePoints().toArray();
        splitRange(chars, 0, chars.length, options, output);
    }

    /** 左闭右开，start 已包含需要重复的上文。 */
    static void splitRange(int[] chars, int start, int end, SplitOptions options, Consumer<String> output) {
        while (start < end) {
            int stop = Math.min(start + options.getChunkSize(), end);
            output.accept(new String(chars, start, stop - start));
            if (stop == end) {
                break;
            }
            start = stop - options.getChunkOverlap();
        }
    }
}
