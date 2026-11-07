package cn.enlev.ainb.framework.common.util.string;

import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.Signature;
import org.aspectj.lang.reflect.SourceLocation;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link StrUtils#joinMethodArgs(JoinPoint)} 的单元测试
 */
public class StrUtilsTest {

    /**
     * 两个不同的 request / response 对象，拼出来的参数串必须完全一样。
     *
     * <p>这是限流与幂等的生命线：Key 由「方法名 + 参数串」算 MD5 得来，
     * 参数串里只要混进一个 identity hash，Key 就每次请求都变，
     * 限流永远不触发、幂等永远判不出重复，而且不报错。
     */
    @Test
    public void testJoinMethodArgs_Servlet对象不参与拼接() {
        String first = StrUtils.joinMethodArgs(joinPointOf(
                new MockHttpServletRequest(), new MockHttpServletResponse(), 1L));
        String second = StrUtils.joinMethodArgs(joinPointOf(
                new MockHttpServletRequest(), new MockHttpServletResponse(), 1L));

        assertEquals(first, second);
        assertEquals(",,1", first);
    }

    @Test
    public void testJoinMethodArgs_文件对象不参与拼接() {
        String result = StrUtils.joinMethodArgs(joinPointOf(
                new MockMultipartFile("file", "a.png", "image/png", new byte[]{1, 2})));

        assertEquals("", result);
    }

    @Test
    public void testJoinMethodArgs_普通参数照常拼接() {
        String result = StrUtils.joinMethodArgs(joinPointOf(1L, "enlev.jpg", null));

        assertEquals("1,enlev.jpg,", result);
    }

    private static JoinPoint joinPointOf(Object... args) {
        return new StubJoinPoint(args);
    }

    /**
     * 只喂 {@link JoinPoint#getArgs()}，其余方法用不到。
     *
     * <p>不用 Mockito：{@code enlev-common} 的 test classpath 上没有它。
     */
    private record StubJoinPoint(Object[] args) implements JoinPoint {

        @Override
        public Object[] getArgs() {
            return args;
        }

        @Override
        public String toShortString() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String toLongString() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Object getThis() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Object getTarget() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Signature getSignature() {
            throw new UnsupportedOperationException();
        }

        @Override
        public SourceLocation getSourceLocation() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getKind() {
            throw new UnsupportedOperationException();
        }

        @Override
        public StaticPart getStaticPart() {
            throw new UnsupportedOperationException();
        }

    }

}
