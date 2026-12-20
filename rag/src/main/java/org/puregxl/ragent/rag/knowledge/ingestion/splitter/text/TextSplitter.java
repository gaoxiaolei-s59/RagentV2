package org.puregxl.ragent.rag.knowledge.ingestion.splitter.text;

import org.puregxl.ragent.rag.knowledge.ingestion.model.SplitOptions;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;

import java.util.function.Consumer;

/** 只处理一个结构单元的正文。逐块交给调用方，达到预览上限时可以立即停止。 */
public interface TextSplitter {

    SplitStrategy strategy();

    /** 长度与重叠均按 Unicode 码点计算，不能切断代理对。 */
    void split(String text, SplitOptions options, Consumer<String> output);
}
