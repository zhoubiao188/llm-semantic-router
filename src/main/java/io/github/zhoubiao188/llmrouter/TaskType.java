package io.github.zhoubiao188.llmrouter;

/**
 * 任务类型。路由规则按任务类型决定默认模型档位。
 */
public enum TaskType {
    /** 高频 FAQ、客服问答 */
    FAQ,
    /** 分类、打标、意图识别 */
    CLASSIFY,
    /** 抽取、结构化输出 */
    EXTRACT,
    /** 推理、诊断、复杂规划 */
    REASONING,
    /** 写作、改写、总结 */
    WRITING
}
