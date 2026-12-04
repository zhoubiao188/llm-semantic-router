package io.github.zhoubiao188.llmrouter.bench;

import io.github.zhoubiao188.llmrouter.LlmRequest;
import io.github.zhoubiao188.llmrouter.TaskType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 生成可重复的合成负载：
 * <ul>
 *   <li>240 次“高频 FAQ”：40 个问题 × 3 种表面写法 × 2 次；</li>
 *   <li>360 次“长尾一次性问题”：8 个意图 × 45 个方面，各出现一次。</li>
 * </ul>
 * 总共 600 次调用。负载固定 seed，任何机器上结果一致。
 */
public final class WorkloadGenerator {

    public static final List<String> ALLOWED_INTENTS = List.of(
            "退款", "发票", "物流", "账号", "优惠券", "退货", "支付", "会员", "通用");

    private static final Map<String, List<String>> FAQ = new LinkedHashMap<>();

    static {
        FAQ.put("退款", List.of("如何申请退款", "怎么申请退款", "退款怎么申请", "怎样申请退款", "退款如何申请"));
        FAQ.put("发票", List.of("如何开发票", "怎么开发票", "发票怎么开", "如何开具发票", "发票如何开具"));
        FAQ.put("物流", List.of("如何查询物流", "怎么查询物流", "物流怎么查询", "如何查询快递", "快递如何查询"));
        FAQ.put("账号", List.of("如何找回账号", "怎么找回账号", "账号怎么找回", "账号如何找回", "如何找回账户"));
        FAQ.put("优惠券", List.of("如何使用优惠券", "怎么使用优惠券", "优惠券怎么使用", "优惠券如何使用", "如何使用代金券"));
        FAQ.put("退货", List.of("如何申请退货", "怎么申请退货", "退货怎么申请", "退货如何申请", "如何申请换货"));
        FAQ.put("支付", List.of("支付失败怎么办", "付款失败怎么办", "支付失败如何处理", "付款失败如何处理", "扣款失败怎么办"));
        FAQ.put("会员", List.of("如何开通会员", "怎么开通会员", "会员怎么开通", "会员如何开通", "如何购买会员"));
    }

    private static final List<String> ASPECTS = List.of(
            "到账时间", "审核时间", "需要材料", "失败原因", "次数限制", "操作流程",
            "收费标准", "最新政策", "常见问题", "联系方式", "办理入口", "处理进度",
            "取消方式", "修改信息", "注意事项", "异常处理", "人工客服", "自助办理",
            "时效说明", "规则说明", "退款比例", "发票类型", "物流范围", "账号安全",
            "优惠券范围", "退货条件", "支付渠道", "会员价格", "积分兑换", "等级规则",
            "适用范围", "使用限制", "办理条件", "申请资格", "有效期限", "到账方式",
            "查询方式", "修改流程", "撤销方式", "补充材料", "申诉渠道", "服务时间",
            "赔付标准", "责任划分", "争议处理");

    private WorkloadGenerator() {
    }

    public static List<LlmRequest> generate(int totalRequests, long seed) {
        List<LlmRequest> workload = new ArrayList<>();

        // 高频 FAQ：每个问题三种写法，再重复两次 => 40 * 3 * 2 = 240
        for (List<String> phrases : FAQ.values()) {
            for (String phrase : phrases) {
                for (String surface : List.of(phrase, "请问" + phrase, phrase + "，谢谢")) {
                    for (int repeat = 0; repeat < 2; repeat++) {
                        workload.add(request(surface));
                    }
                }
            }
        }

        // 长尾一次性问题：8 * 45 = 360
        List<String> intents = new ArrayList<>(FAQ.keySet());
        for (String intent : intents) {
            for (String aspect : ASPECTS) {
                workload.add(request("请问" + intent + aspect + "是什么？"));
            }
        }

        Collections.shuffle(workload, new Random(seed));
        if (totalRequests < workload.size()) {
            return new ArrayList<>(workload.subList(0, totalRequests));
        }
        return workload;
    }

    /** 同义问题对：同一意图内的任意两句。 */
    public static List<String[]> paraphrasePairs() {
        List<String[]> pairs = new ArrayList<>();
        for (List<String> phrases : FAQ.values()) {
            for (int i = 0; i < phrases.size(); i++) {
                for (int j = i + 1; j < phrases.size(); j++) {
                    pairs.add(new String[]{phrases.get(i), phrases.get(j)});
                }
            }
        }
        return pairs;
    }

    /** 易混淆意图对：用它们的问法做笛卡尔积，观察是否会被误命中。 */
    public static List<String[]> confusablePairs() {
        String[][] intentPairs = {
                {"退款", "退货"},
                {"发票", "支付"},
                {"账号", "会员"},
                {"物流", "退货"},
                {"优惠券", "支付"},
                {"退款", "支付"},
                {"发票", "退货"},
                {"账号", "物流"}
        };
        List<String[]> pairs = new ArrayList<>();
        for (String[] pair : intentPairs) {
            for (String left : FAQ.get(pair[0])) {
                for (String right : FAQ.get(pair[1])) {
                    pairs.add(new String[]{left, right});
                }
            }
        }
        return pairs;
    }

    /**
     * 困难负样本：长尾问题使用同一个模板，只换意图。
     * 例如“支付失败原因是什么” vs “会员失败原因是什么”，
     * 字面相似度很高，但答案完全不同。
     */
    public static List<String[]> confusableLongTailPairs() {
        String[][] intentPairs = {
                {"退款", "退货"},
                {"发票", "支付"},
                {"账号", "会员"},
                {"物流", "退货"},
                {"优惠券", "支付"},
                {"退款", "支付"},
                {"发票", "退货"},
                {"账号", "物流"}
        };
        List<String[]> pairs = new ArrayList<>();
        for (String[] pair : intentPairs) {
            for (String aspect : ASPECTS) {
                pairs.add(new String[]{
                        "请问" + pair[0] + aspect + "是什么？",
                        "请问" + pair[1] + aspect + "是什么？"});
            }
        }
        return pairs;
    }

    public static int faqIntentCount() {
        return FAQ.size();
    }

    private static LlmRequest request(String question) {
        return new LlmRequest("tenant-demo", TaskType.FAQ, question, "faq-v3", true,
                io.github.zhoubiao188.llmrouter.ModelTier.PRO, 0.01);
    }
}
