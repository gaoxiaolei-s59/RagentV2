package org.puregxl.ragent.rag.knowledge.ingestion.splitter.text;

import org.puregxl.ragent.rag.knowledge.ingestion.model.SplitOptions;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/**
 * 按空行、换行、句末、空白逐级细分。每层先合并放得下的完整单元，
 * 只有单个单元超长才进入下一层。递归深度只与分隔符种类有关。
 */
@Component
public class RecursiveTextSplitter implements TextSplitter {
    @Override
    public SplitStrategy strategy() {
        return SplitStrategy.RECURSIVE;
    }

    @Override
    public void split(String text, SplitOptions options, Consumer<String> output) {
        int[] chars = text.codePoints().toArray();
        splitRange(chars, 0, chars.length, 0, options, output);
    }

    /** from 指向尚未输出的第一个码点。重叠区只用于输出，不会重复参与分隔符查找。 */
    private void splitRange(int[] chars, int from, int end, int level, SplitOptions options, Consumer<String> output) {
        int size = options.getChunkSize();
        int overlap = options.getChunkOverlap();
        int start = Math.max(0, from - overlap);
        if (end - start <= size || level == 4) {
            FixedSizeTextSplitter.splitRange(chars, start, end, options, output);
            return;
        }

        int pending = from;
        int unitStart = from;
        for (int i = from; i < end; i++) {
            if (i + 1 < end && !isBoundary(chars, i, unitStart, level)) {
                continue;
            }
            // 句末的换行与连续空行留在原段，避免单独形成只有换行符的片段。
            while (i + 1 < end && (chars[i + 1] == '\n' || chars[i + 1] == '\r')) {
                i++;
            }
            int stop = i + 1;
            // 加入当前单元会超限，先输出之前已合并的单元。
            if (stop - start > size && pending < unitStart) {
                output.accept(new String(chars, start, unitStart - start));
                pending = unitStart;
                start = Math.max(0, pending - overlap);
            }
            if (stop - start > size) {
                splitRange(chars, unitStart, stop, level + 1, options, output);
                pending = stop;
                start = Math.max(0, pending - overlap);
            }
            unitStart = stop;
        }
        if (pending < end) {
            output.accept(new String(chars, start, end - start));
        }
    }

    /** 分隔符留在前一单元，保证零重叠时可直接拼回原文。兼容关闭清洗时的 CRLF。 */
    private boolean isBoundary(int[] chars, int i, int unitStart, int level) {
        return switch (level) {
            case 0 -> chars[i] == '\n' && (i > unitStart && chars[i - 1] == '\n'
                    || i >= unitStart + 2 && chars[i - 1] == '\r' && chars[i - 2] == '\n');
            case 1 -> chars[i] == '\n';
            case 2 -> "。！？；.!?;".indexOf(chars[i]) >= 0;
            case 3 -> Character.isWhitespace(chars[i]);
            default -> throw new IllegalArgumentException("未知的分隔符层级");
        };
    }
}
