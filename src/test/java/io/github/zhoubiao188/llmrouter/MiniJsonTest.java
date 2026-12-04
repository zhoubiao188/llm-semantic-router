package io.github.zhoubiao188.llmrouter;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiniJsonTest {

    @Test
    void parsesNestedJsonAndEscapes() {
        String json = "{\"intent\":\"退款\",\"answer\":\"line1\\nline2 \\\"quoted\\\"\","
                + "\"n\":3,\"pi\":2.5,\"ok\":true,\"none\":null,"
                + "\"arr\":[1,\"x\",false],\"u\":\"\\u4f60\\u597d\"}";

        Map<String, Object> root = MiniJson.asObject(MiniJson.parse(json));

        assertEquals("退款", root.get("intent"));
        assertEquals("line1\nline2 \"quoted\"", root.get("answer"));
        assertEquals(3L, root.get("n"));
        assertEquals(2.5, root.get("pi"));
        assertEquals(true, root.get("ok"));
        assertTrue(root.containsKey("none"));
        assertEquals(null, root.get("none"));
        assertEquals(List.of(1L, "x", false), root.get("arr"));
        assertEquals("你好", root.get("u"));
    }

    @Test
    void stringifyThenParseRoundTrips() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("intent", "退款");
        body.put("answer", "他说：\"可以\"\n第二行");
        body.put("tokens", 12);
        body.put("ok", true);

        String json = MiniJson.stringify(body);
        Map<String, Object> parsed = MiniJson.asObject(MiniJson.parse(json));

        assertEquals("退款", parsed.get("intent"));
        assertEquals("他说：\"可以\"\n第二行", parsed.get("answer"));
        assertEquals(12L, parsed.get("tokens"));
        assertEquals(true, parsed.get("ok"));
    }

    @Test
    void rejectsMalformedJson() {
        assertThrows(IllegalArgumentException.class, () -> MiniJson.parse("{\"a\":1"));
        assertThrows(IllegalArgumentException.class, () -> MiniJson.parse("{\"a\":1} trailing"));
        assertThrows(IllegalArgumentException.class, () -> MiniJson.parse("{a:1}"));
        assertThrows(IllegalArgumentException.class, () -> MiniJson.parse("\"unterminated"));
    }

    @Test
    void asObjectRejectsNonObject() {
        assertThrows(IllegalArgumentException.class, () -> MiniJson.asObject(MiniJson.parse("[1,2]")));
    }
}
