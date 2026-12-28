package org.puregxl.ragent.rag.rag.service.impl;

import org.puregxl.ragent.rag.conversation.model.ChatCitation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 只识别本轮 JSON 中的 [正整数]，并在引用首次出现时发送来源。调用方串行处理增量。 */
final class CitationFilter {
    private static final Pattern MARKER = Pattern.compile("\\[([0-9]+)]");
    private final List<ChatCitation> allowed;
    private final Map<Integer, ChatCitation> used = new LinkedHashMap<>();
    private String pending = "";

    CitationFilter(List<ChatCitation> allowed) {
        this.allowed = allowed;
    }

    String accept(String delta, Consumer<ChatCitation> publish) {
        String input = pending + delta;
        pending = "";
        // 模型可能把 “[” 和 “1]” 拆成多次回调，暂存尾部未闭合的编号。
        int start = input.lastIndexOf('[');
        if (start >= 0 && input.substring(start + 1).matches("[0-9]*")) {
            pending = input.substring(start);
            input = input.substring(0, start);
        }
        Matcher matcher = MARKER.matcher(input);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String digits = matcher.group(1);
            int ref = digits.length() > 9 || digits.startsWith("0") ? 0 : Integer.parseInt(digits);
            boolean valid = ref > 0 && ref <= allowed.size();
            if (valid && used.putIfAbsent(ref, allowed.get(ref - 1)) == null) {
                publish.accept(allowed.get(ref - 1));
            }
            matcher.appendReplacement(result, valid ? matcher.group() : "");
        }
        return matcher.appendTail(result).toString();
    }

    String flush() {
        String tail = pending;
        pending = "";
        return tail;
    }

    List<ChatCitation> citations() {
        return List.copyOf(used.values());
    }
}
