package io.github.zhoubiao188.llmrouter;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonOutputValidatorTest {

    private final JsonOutputValidator validator =
            new JsonOutputValidator(Set.of("退款", "发票", "物流"));

    @Test
    void acceptsValidJson() {
        var result = validator.validate(jsonRequest(), response("{\"intent\":\"退款\",\"answer\":\"1-3 个工作日退回\"}"));
        assertTrue(result.valid());
    }

    @Test
    void acceptsJsonWrappedInCodeFence() {
        var result = validator.validate(jsonRequest(),
                response("```json\n{\"intent\":\"退款\",\"answer\":\"1-3 个工作日退回\"}\n```"));
        assertTrue(result.valid());
    }

    @Test
    void rejectsTruncatedJson() {
        var result = validator.validate(jsonRequest(), response("{\"intent\":\"退款\",\"answer\":\"1-3"));
        assertFalse(result.valid());
    }

    @Test
    void rejectsMissingAnswer() {
        var result = validator.validate(jsonRequest(), response("{\"intent\":\"退款\"}"));
        assertFalse(result.valid());
    }

    @Test
    void rejectsUnknownIntent() {
        var result = validator.validate(jsonRequest(), response("{\"intent\":\"未知\",\"answer\":\"这是一个足够长的回答\"}"));
        assertFalse(result.valid());
    }

    @Test
    void plainTextRequestsOnlyNeedNonEmptyText() {
        LlmRequest textRequest = new LlmRequest("t", TaskType.WRITING, "写一句总结", "v1", false, ModelTier.PRO, 0.01);
        assertTrue(validator.validate(textRequest, response("这是一段足够长的总结文本")).valid());
        assertFalse(validator.validate(textRequest, response("短")).valid());
    }

    private static LlmRequest jsonRequest() {
        return LlmRequest.faq("t", "如何申请退款");
    }

    private static LlmResponse response(String text) {
        return new LlmResponse(text, "m", ModelTier.LITE, 10, 10, 100, false);
    }
}
