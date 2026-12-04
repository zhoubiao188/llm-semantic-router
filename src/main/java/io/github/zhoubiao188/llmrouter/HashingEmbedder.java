package io.github.zhoubiao188.llmrouter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 零依赖的演示 Embedder：
 * <ul>
 *   <li>先做 QueryNormalizer 归一化；</li>
 *   <li>用小型领域词典做最长匹配分词，未登录字按单字处理；</li>
 *   <li>token 哈希到固定维度，词频加权后 L2 归一化。</li>
 * </ul>
 *
 * <p>它擅长处理 FAQ 里的同义改写和重复问法，但不具备真正的语义泛化能力。
 * 生产请替换为 bge-m3 / text-embedding-3 等模型。</p>
 */
public final class HashingEmbedder implements Embedder {

    private static final int DEFAULT_DIM = 2048;

    /** 领域词表 + 常见问法，最长匹配优先。 */
    private static final Set<String> VOCAB = buildVocab();

    private static final List<String> VOCAB_BY_LENGTH;

    static {
        List<String> list = new ArrayList<>(VOCAB);
        list.sort(Comparator.comparingInt(String::length).reversed());
        VOCAB_BY_LENGTH = List.copyOf(list);
    }

    private final int dimension;

    public HashingEmbedder() {
        this(DEFAULT_DIM);
    }

    public HashingEmbedder(int dimension) {
        if (dimension <= 0) {
            throw new IllegalArgumentException("dimension must be positive");
        }
        this.dimension = dimension;
    }

    @Override
    public String normalize(String text) {
        return QueryNormalizer.normalize(text);
    }

    @Override
    public float[] embed(String text) {
        String normalized = normalize(text);
        List<String> tokens = tokenize(normalized);
        if (tokens.isEmpty()) {
            return new float[dimension];
        }

        Map<String, Integer> tf = new HashMap<>();
        for (String token : tokens) {
            tf.merge(token, 1, Integer::sum);
        }

        float[] vector = new float[dimension];
        for (Map.Entry<String, Integer> e : tf.entrySet()) {
            int idx = Math.floorMod(mix(e.getKey()), dimension);
            vector[idx] += (float) (1.0 + Math.log(e.getValue()));
        }
        return Vectors.l2Normalize(vector);
    }

    @Override
    public int dimension() {
        return dimension;
    }

    /**
     * 最长匹配 + 未登录单字。返回可读 token，便于测试与解释。
     */
    static List<String> tokenize(String normalized) {
        List<String> tokens = new ArrayList<>();
        int i = 0;
        int n = normalized.length();
        while (i < n) {
            String match = null;
            int maxLen = Math.min(6, n - i);
            for (int len = maxLen; len >= 1; len--) {
                String candidate = normalized.substring(i, i + len);
                if (VOCAB.contains(candidate)) {
                    match = candidate;
                    break;
                }
            }
            if (match != null) {
                tokens.add(match);
                i += match.length();
            } else {
                int cp = normalized.codePointAt(i);
                tokens.add(new String(Character.toChars(cp)));
                i += Character.charCount(cp);
            }
        }
        return tokens;
    }

    private static Set<String> buildVocab() {
        String[] words = {
                // 意图
                "退款", "发票", "物流", "账号", "优惠券", "退货", "支付", "会员",
                "订单修改", "取消订单", "投诉", "人工客服", "通用",
                // 动作 / 名词
                "申请", "查询", "找回", "使用", "开通", "开具", "处理", "失败", "成功",
                "到账", "审核", "材料", "流程", "时间", "多久", "次数", "限制", "原因",
                "修改", "绑定", "解绑", "注销", "注册", "登录", "密码", "手机号", "验证码",
                "抬头", "税号", "单号", "签收", "异常", "期限", "运费", "承担", "方式",
                "门槛", "过期", "权益", "积分", "等级", "升级", "续费", "自动续费",
                "地址", "订单", "商品", "包裹", "快递", "发货", "配送", "退钱", "退费",
                "换货", "代金券", "付款", "扣款", "购买", "重置", "查", "看",
                // 疑问词
                "如何", "什么", "哪些", "哪里", "为什么", "能否", "可以", "需要", "支持",
                "是否", "怎样", "怎么", "多少",
                // 长尾问题里的常见词
                "情况", "说明", "规则", "政策", "入口", "状态", "费用", "条件", "范围",
                "时效", "比例", "类型", "渠道", "价格", "兑换", "安全", "人工", "客服",
                "自助", "进度", "注意", "事项", "最新", "常见", "问题", "联系方式",
                "收费标准", "处理进度", "取消方式", "修改信息", "注意事项", "异常处理",
                "自助办理", "时效说明", "规则说明", "退款比例", "发票类型", "物流范围",
                "账号安全", "券使用范围", "退货条件", "支付渠道", "会员价格", "积分兑换",
                "等级规则",
                // 长尾方面词（避免未登录词被拆成单字，导致跨意图误命中）
                "到账时间", "审核时间", "需要材料", "失败原因", "次数限制", "操作流程",
                "最新政策", "常见问题", "办理入口", "适用范围", "使用限制", "办理条件",
                "申请资格", "有效期限", "到账方式", "查询方式", "修改流程", "撤销方式",
                "补充材料", "申诉渠道", "服务时间", "赔付标准", "责任划分", "争议处理",
                "优惠券范围", "操作流程", "办理入口"
        };
        Set<String> set = new HashSet<>();
        for (String w : words) {
            set.add(w);
        }
        return set;
    }

    private static int mix(String key) {
        long h = 1125899906842597L;
        for (int i = 0; i < key.length(); i++) {
            h = 31 * h + key.charAt(i);
        }
        h ^= (h >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        return (int) h;
    }
}
