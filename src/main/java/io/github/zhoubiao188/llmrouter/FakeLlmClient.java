package io.github.zhoubiao188.llmrouter;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 确定性演示客户端：
 * <ul>
 *   <li>不访问网络，按问题关键词返回固定的客服答案；</li>
 *   <li>低成本档位有更高的 JSON 输出失败率，用于演示“校验失败后升级”；</li>
 *   <li>延迟为按档位设定的模拟值，便于对比 P50/P95。</li>
 * </ul>
 */
public final class FakeLlmClient implements LlmClient {

    private static final Map<String, String[]> KEYWORDS = new LinkedHashMap<>();
    private static final Map<String, String> ANSWERS = new LinkedHashMap<>();

    static {
        KEYWORDS.put("退款", new String[]{"退款", "退钱", "退费"});
        KEYWORDS.put("发票", new String[]{"发票", "开票"});
        KEYWORDS.put("物流", new String[]{"物流", "快递", "包裹", "发货"});
        KEYWORDS.put("账号", new String[]{"账号", "账户", "登录", "密码", "手机号"});
        KEYWORDS.put("优惠券", new String[]{"优惠券", "代金券", "券"});
        KEYWORDS.put("退货", new String[]{"退货", "换货"});
        KEYWORDS.put("支付", new String[]{"支付", "付款", "扣款"});
        KEYWORDS.put("会员", new String[]{"会员", "积分", "等级"});
        KEYWORDS.put("订单修改", new String[]{"修改地址", "改地址", "修改订单"});
        KEYWORDS.put("取消订单", new String[]{"取消订单", "取消"});
        KEYWORDS.put("投诉", new String[]{"投诉"});
        KEYWORDS.put("人工客服", new String[]{"人工", "客服"});

        ANSWERS.put("退款", "退款申请提交后 1-3 个工作日审核，审核通过后原路退回，可在订单详情查看进度。");
        ANSWERS.put("发票", "在订单详情页点击「申请发票」，填写抬头与税号，电子发票会在 24 小时内发送到邮箱。");
        ANSWERS.put("物流", "物流信息可在订单详情页查看；若 48 小时无更新，可联系客服核实包裹状态。");
        ANSWERS.put("账号", "在登录页点击「忘记密码」，通过手机号验证码重置密码；账号申诉需提供注册手机号。");
        ANSWERS.put("优惠券", "优惠券在结算页选择使用，需满足门槛与有效期；每笔订单限用一张，不与其他券叠加。");
        ANSWERS.put("退货", "签收后 7 天内可申请退货，商品需保持完好；审核通过后按页面提示寄回并填写单号。");
        ANSWERS.put("支付", "支付失败请先确认余额与限额，稍后重试；若已扣款未到账，通常 24 小时内自动原路退回。");
        ANSWERS.put("会员", "会员可在「我的-会员中心」开通或续费，支持按月/按年；权益即时生效，可在会员中心查看。");
        ANSWERS.put("订单修改", "订单在发货前可修改收货地址；已发货订单需联系承运方改址，可能产生额外费用。");
        ANSWERS.put("取消订单", "未支付订单可直接取消；已支付订单需在发货前申请取消，退款按原支付渠道退回。");
        ANSWERS.put("投诉", "投诉可在订单详情页提交，或联系人工客服；我们会在 24 小时内响应并给出处理方案。");
        ANSWERS.put("人工客服", "人工客服服务时间为 9:00-21:00，可在 App「我的-客服」进入，紧急问题请附订单号。");
        ANSWERS.put("通用", "已收到你的问题，请补充订单号或截图，我们会尽快核实并回复。");
    }

    @Override
    public LlmResponse complete(LlmRequest request, ModelTier tier) {
        long seed = mix(request.tenantId() + '|' + request.question() + '|' + tier.name());
        String intent = detectIntent(request.question());
        String answer = ANSWERS.getOrDefault(intent, ANSWERS.get("通用"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("intent", intent);
        body.put("answer", answer);
        String validJson = MiniJson.stringify(body);

        int failurePerMille = switch (tier) {
            case LITE -> 180;
            case STANDARD -> 60;
            case PRO -> 10;
        };
        boolean invalid = Math.floorMod(seed, 1000) < failurePerMille;
        String text;
        if (invalid) {
            // 两种常见坏输出：JSON 被截断 / 缺少 answer 字段
            text = Math.floorMod(seed >>> 8, 2) == 0
                    ? validJson.substring(0, validJson.length() / 2)
                    : "{\"intent\":\"" + intent + "\"}";
        } else {
            text = validJson;
        }

        long latency = switch (tier) {
            case LITE -> 110 + Math.floorMod(seed >>> 16, 50);
            case STANDARD -> 280 + Math.floorMod(seed >>> 16, 90);
            case PRO -> 650 + Math.floorMod(seed >>> 16, 160);
        };

        int inputTokens = TokenEstimator.estimate(request.question()) + 160;
        int outputTokens = TokenEstimator.estimate(text);
        String model = "demo-" + tier.name().toLowerCase();

        return new LlmResponse(text, model, tier, inputTokens, outputTokens, latency, false);
    }

    static String detectIntent(String question) {
        for (Map.Entry<String, String[]> e : KEYWORDS.entrySet()) {
            for (String keyword : e.getValue()) {
                if (question.contains(keyword)) {
                    return e.getKey();
                }
            }
        }
        return "通用";
    }

    private static long mix(String key) {
        long h = 1125899906842597L;
        for (int i = 0; i < key.length(); i++) {
            h = 31 * h + key.charAt(i);
        }
        h ^= (h >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        return h;
    }
}
