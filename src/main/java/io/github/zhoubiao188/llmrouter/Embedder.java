package io.github.zhoubiao188.llmrouter;

/**
 * 文本归一化 + 向量化。生产环境把 HashingEmbedder 换成
 * text-embedding-3-small / bge-m3 等真实 embedding 即可，其余代码不用改。
 */
public interface Embedder {

    /** 归一化文本，用于精确匹配 key。 */
    String normalize(String text);

    /** 向量化（内部应先 normalize）。 */
    float[] embed(String text);

    int dimension();
}
