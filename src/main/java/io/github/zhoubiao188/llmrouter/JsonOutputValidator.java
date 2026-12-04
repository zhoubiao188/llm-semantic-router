package io.github.zhoubiao188.llmrouter;

import java.util.Map;
import java.util.Set;

/**
 * 校验模型是否返回符合约定的 JSON：
 * {"intent": "...", "answer": "..."}。
 * 兼容模型把 JSON 包在 ```json 代码块里的情况。
 */
public final class JsonOutputValidator implements ResponseValidator {

    private final Set<String> allowedIntents;

    public JsonOutputValidator(Set<String> allowedIntents) {
        this.allowedIntents = Set.copyOf(allowedIntents);
    }

    @Override
    public ValidationResult validate(LlmRequest request, LlmResponse response) {
        String text = stripFences(response.text());
        if (text.isBlank()) {
            return ValidationResult.fail("empty response");
        }
        if (!request.requireJson()) {
            return text.length() >= 10
                    ? ValidationResult.ok()
                    : ValidationResult.fail("text too short");
        }

        try {
            Object parsed = MiniJson.parse(text);
            if (!(parsed instanceof Map<?, ?> map)) {
                return ValidationResult.fail("not a JSON object");
            }
            Object intent = map.get("intent");
            Object answer = map.get("answer");
            if (!(intent instanceof String intentText) || intentText.isBlank()) {
                return ValidationResult.fail("missing intent");
            }
            if (!(answer instanceof String answerText) || answerText.length() < 8) {
                return ValidationResult.fail("answer too short");
            }
            if (!allowedIntents.isEmpty() && !allowedIntents.contains(intentText)) {
                return ValidationResult.fail("unknown intent: " + intentText);
            }
            return ValidationResult.ok();
        } catch (RuntimeException e) {
            return ValidationResult.fail("invalid JSON: " + e.getMessage());
        }
    }

    static String stripFences(String text) {
        String t = text == null ? "" : text.trim();
        if (t.startsWith("```")) {
            int firstNewline = t.indexOf('\n');
            if (firstNewline > 0) {
                t = t.substring(firstNewline + 1);
            }
            int end = t.lastIndexOf("```");
            if (end >= 0) {
                t = t.substring(0, end);
            }
        }
        return t.trim();
    }
}
