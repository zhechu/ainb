package cn.enlev.ainb.module.system.framework.permission.core.scan;

import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.system.dal.dataobject.permission.ResourceDO;
import cn.enlev.ainb.module.system.framework.permission.config.PermissionConfiguration;
import cn.enlev.ainb.module.system.service.permission.ResourceService;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * {@link PermissionDriftDetector} 里「承载行<b>建不出来</b>」那一支的单元测试类
 *
 * <h3>为什么要单开一个上下文</h3>
 *
 * 约定式推导会把代码里扫到的每一个权限串都补建出承载行，于是「漂移」在正常运行里
 * 几乎不可能出现 —— 它只剩一种触发方式：{@code ResourceService#createResource} 抛异常。
 * 而 {@link PermissionDriftDetectorTest} 那个上下文要的是「真的往 H2 里写」，
 * 两边对同一个 Bean 的期望互斥，所以拆开。
 *
 * <h3>🔴 这一支不能因为「几乎不可能」就不测</h3>
 *
 * 漂移检测原本的断言是「代码里有、库里没有承载行 ⟹ 鉴权永远返回 false」，
 * 而那个断言在自动补建之后对<b>绝大多数</b>情形都成了假话（见 detect 里那段注释），
 * 修法是把 missing 收窄成「推导也没建出来的」。收窄之后如果没有本类，
 * {@code missing} 就再也没有任何测试覆盖 —— 下一个人完全可以把它整个删掉而全绿，
 * 那时唯一还会真报漂移的情形就静默消失了：建失败时 detector 只打一条
 * 「创建资源节点失败」的 WARN，而那条 WARN 说的是<b>单个</b>权限串，
 * 读日志的人看不出它意味着那个功能对所有人都不可用。
 *
 * @author 走进新时代
 */
@Import({PermissionDriftDetector.class, CollapsedResourceLocator.class, PermissionConfiguration.class})
public class PermissionDriftDetectorCreateFailureTest extends BaseDbUnitTest {

    @Resource
    private PermissionDriftDetector detector;

    /** 建承载行<b>必然失败</b>的那个 ResourceService。本类不验写库，只验失败之后的报告形状 */
    @MockitoBean
    private ResourceService resourceService;

    @Test
    public void testDetect_承载行建不出来_仍然报漂移() {
        when(resourceService.createResource(any(ResourceDO.class)))
                .thenThrow(new IllegalStateException("模拟建不出来"));

        PermissionDriftDetector.DriftReport report = detector.detect(Set.of("system:user:queery"));

        assertTrue(report.hasDrift(), "推导补不出承载行，这个权限的鉴权确实永远返回 false");
        assertTrue(report.missing().contains("system:user:queery"),
                "建失败的那个必须留在 missing 里");
        assertTrue(report.newlyRegistered().isEmpty(),
                "一个都没建成功，就不该有「本次新登记」——那一栏的承诺是「承载行已经建好了」");
        assertEquals(0, report.created());
    }

}
