package cn.enlev.ainb.framework.common.util.string;

import cn.hutool.core.text.StrPool;
import cn.hutool.core.util.ArrayUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.extra.pinyin.PinyinUtil;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpSession;
import org.aspectj.lang.JoinPoint;
import org.springframework.web.multipart.MultipartFile;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 字符串工具类
 *
 * @author 芋道源码
 */
public class StrUtils {

    public static String maxLength(CharSequence str, int maxLength) {
        return StrUtil.maxLength(str, maxLength - 3); // -3 的原因，是该方法会补充 ... 恰好
    }

    /**
     * 给定字符串是否以任何一个字符串开始
     * 给定字符串和数组为空都返回 false
     *
     * @param str      给定字符串
     * @param prefixes 需要检测的开始字符串
     * @since 3.0.6
     */
    public static boolean startWithAny(String str, Collection<String> prefixes) {
        if (StrUtil.isEmpty(str) || ArrayUtil.isEmpty(prefixes)) {
            return false;
        }

        for (CharSequence suffix : prefixes) {
            if (StrUtil.startWith(str, suffix, false)) {
                return true;
            }
        }
        return false;
    }

    public static List<Long> splitToLong(String value, CharSequence separator) {
        long[] longs = StrUtil.splitToLong(value, separator);
        return Arrays.stream(longs).boxed().collect(Collectors.toList());
    }

    public static Set<Long> splitToLongSet(String value) {
        return splitToLongSet(value, StrPool.COMMA);
    }

    public static Set<Long> splitToLongSet(String value, CharSequence separator) {
        long[] longs = StrUtil.splitToLong(value, separator);
        return Arrays.stream(longs).boxed().collect(Collectors.toSet());
    }

    public static List<Integer> splitToInteger(String value, CharSequence separator) {
        int[] integers = StrUtil.splitToInt(value, separator);
        return Arrays.stream(integers).boxed().collect(Collectors.toList());
    }

    /**
     * 移除字符串中，包含指定字符串的行
     *
     * @param content 字符串
     * @param sequence 包含的字符串
     * @return 移除后的字符串
     */
    public static String removeLineContains(String content, String sequence) {
        if (StrUtil.isEmpty(content) || StrUtil.isEmpty(sequence)) {
            return content;
        }
        return Arrays.stream(content.split("\n"))
                .filter(line -> !line.contains(sequence))
                .collect(Collectors.joining("\n"));
    }

    /**
     * 转小写拼音，字之间以空格分隔，便于调用方按需拼接 / 取首字母 / 拼音搜索
     *
     * 例：「老张」→ "lao zhang"、「ZhangSan」→ "zhangsan"
     * 英文 / 数字 / 符号原样返回，空值返回 null
     *
     * 注意：底层依赖 hutool-extra 的 {@link PinyinUtil}，需要业务模块自行引入拼音引擎依赖
     * （pinyin4j / TinyPinyin / Bopomofo4j 任选其一），否则运行时会抛 NoClassDefFoundError
     *
     * @param str 字符串
     * @return 拼音串（保留空格分隔）
     */
    public static String toPinyin(String str) {
        if (StrUtil.isBlank(str)) {
            return null;
        }
        return PinyinUtil.getPinyin(str);
    }

    /**
     * 拼接方法的参数
     *
     * 特殊：排除一些无法序列化的参数，如 ServletRequest、ServletResponse、MultipartFile
     *
     * <p>🔴 排除动作必须用 {@code instanceof}，不能只比类名前缀。容器注入进来的实现类
     * 不叫 {@code jakarta.servlet.*}：Tomcat 给的是
     * {@code org.apache.catalina.connector.RequestFacade} / {@code ResponseFacade}，
     * 两者都没有覆写 {@code toString()}，于是落到 {@code Object} 的 identity hash ——
     * <b>每次请求都不一样</b>。限流 / 幂等的 Key 里带上它，Key 就每次都变，
     * 限流永远不触发、幂等永远判不出重复，而且<b>不报任何错</b>。
     * 单测里的 {@code MockMultipartFile}（{@code org.springframework.mock.web}）同理。
     *
     * <p>⚠️ 这里只看参数<b>本身</b>，看不到 VO 里包着的那一个。所以凡是持有
     * {@link MultipartFile}（或任何 identity toString 的对象）的请求 VO，
     * 都必须给该字段加 {@code @ToString.Exclude}，否则同样的静默失效会重演一遍。
     * 参照 {@code FileUploadReqVO#file}。
     *
     * <p>🔴 <b>谁还在调本方法</b>：限流那四个解析器里只剩
     * {@code DefaultRateLimiterKeyResolver}（另外三个已改成只按各自维度分桶，
     * 理由见 {@code UserRateLimiterKeyResolver} 的类注释），以及幂等的两个解析器 ——
     * 幂等<b>必须</b>算参数，「同一个人把同一份载荷提交两次」正是它要判的那件事。
     * 所以本方法不是历史遗留，别顺手删。
     *
     * @param joinPoint 连接点
     * @return 拼接后的参数
     */
    public static String joinMethodArgs(JoinPoint joinPoint) {
        Object[] args = joinPoint.getArgs();
        if (ArrayUtil.isEmpty(args)) {
            return "";
        }
        return ArrayUtil.join(args, ",", item -> {
            if (item == null) {
                return "";
            }
            if (item instanceof ServletRequest || item instanceof ServletResponse
                    || item instanceof HttpSession || item instanceof MultipartFile) {
                return "";
            }
            // 讨论可见：https://t.zsxq.com/XUJVk、https://t.zsxq.com/MnKcL
            String clazzName = item.getClass().getName();
            if (StrUtil.startWithAny(clazzName, "javax.servlet", "jakarta.servlet", "org.springframework.web")) {
                return "";
            }
            return item;
        });
    }

}
