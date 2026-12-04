package io.github.zhoubiao188.llmrouter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 轻量查询归一化：
 * 1) 去掉“请问 / 谢谢 / 一下”等社交词；
 * 2) 把常见同义词映射到统一词（退钱/退费 -> 退款）；
 * 3) 去掉标点与空白。
 *
 * <p>这是为了让零依赖的离线 demo 也能体现“语义缓存”的效果。
 * 生产环境可以保留这层归一化（降噪、提高命中稳定性），
 * 但向量化应换成真实 embedding 模型，否则同义改写仍然会漏命中。</p>
 */
public final class QueryNormalizer {

    private static final List<Map.Entry<String, String>> REPLACEMENTS;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        // 社交词
        m.put("请问", "");
        m.put("麻烦你", "");
        m.put("麻烦", "");
        m.put("谢谢", "");
        m.put("一下", "");
        m.put("呢", "");
        m.put("吗", "");
        m.put("呀", "");

        // 领域同义词
        m.put("退钱", "退款");
        m.put("退费", "退款");
        m.put("退还", "退款");
        m.put("开发票", "发票");
        m.put("开具发票", "发票");
        m.put("发票开具", "发票");
        m.put("开票", "发票");
        m.put("查快递", "查询物流");
        m.put("查物流", "查询物流");
        m.put("快递", "物流");
        m.put("配送", "物流");
        m.put("发货", "物流");
        m.put("登陆", "登录");
        m.put("账户", "账号");
        m.put("帐号", "账号");
        m.put("代金券", "优惠券");
        m.put("优惠码", "优惠券");
        m.put("换货", "退货");
        m.put("退换", "退货");
        m.put("付款", "支付");
        m.put("扣款", "支付");
        m.put("付钱", "支付");

        // 疑问 / 动作
        m.put("怎么办", "如何处理");
        m.put("怎么处理", "如何处理");
        m.put("怎样处理", "如何处理");
        m.put("怎么", "如何");
        m.put("怎样", "如何");
        m.put("咋", "如何");
        m.put("查看", "查询");
        m.put("多长时间", "多久");
        m.put("几天", "多久");
        m.put("购买", "开通");

        REPLACEMENTS = new ArrayList<>(m.entrySet());
        REPLACEMENTS.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> e.getKey().length()).reversed());
    }

    private QueryNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String s = text.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> e : REPLACEMENTS) {
            if (!e.getKey().isEmpty() && s.contains(e.getKey())) {
                s = s.replace(e.getKey(), e.getValue());
            }
        }
        // 单独的“查”补成“查询”，但不要破坏已有的“查询”
        s = s.replaceAll("查(?!询)", "查询");
        // 只保留汉字、拉丁字母、数字
        return s.replaceAll("[^\\p{IsHan}a-z0-9]+", "");
    }
}
