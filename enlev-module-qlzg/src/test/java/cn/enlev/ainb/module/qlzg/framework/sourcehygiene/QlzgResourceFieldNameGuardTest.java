package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 启凌智估的一条注入纪律：<b>{@code @Resource} 的字段名，不许是别的类型已经占住的 Bean 名</b>。
 *
 * <h3>为什么要有这条守卫</h3>
 * 本模块的 Service 一律把类型上的 {@code Qlzg} 前缀在字段名里省掉
 * （{@code materialMapper}、{@code categoryService}……读起来确实干净）。
 * 而 {@code @Resource} 是<b>按名字优先</b>的：只有容器里<b>不存在</b>那个名字时，
 * 它才退化成按类型找。于是一旦别处有个 Bean 正好叫这个名字，注入到的就是<b>那个</b>，
 * 类型对不上，抛
 * {@code BeanNotOfRequiredTypeException: Bean named 'xxx' is expected to be of type
 * 'QlzgXxx' but was actually of type 'jdk.proxy2.$ProxyNNN'}。
 *
 * <p>🔴 这不是假设，2026-10-30 就中招过一次：
 * {@code @Resource private QlzgSubjectMapper subjectMapper;} 撞上了
 * {@code cn.enlev.ainb.module.system.dal.mysql.permission.SubjectMapper}
 * （授权主体 —— 跟评估标的是两个毫不相干的领域概念，只是撞了名）。
 * 三处注入点全中，<b>整个应用起不来</b>。qlzg 依赖 system，那个 Bean 在任何部署形态下都在。
 *
 * <h3>🔴 为什么用扫源码，而不是让 Spring 起一次上下文</h3>
 * 起上下文当然也能发现，但它的代价与失焦程度都不划算：
 * 这个错只在 {@code refresh()} 时报一次，报错信息指向 Spring 内部栈，
 * 读的人第一反应是「测试上下文配错了」而不是「我的字段名撞了」。
 * 而且它在<b>部署</b>时才炸 —— 本地跑 {@code mvn test} 只要没有哪个测试恰好注入到这个 Service，
 * 就是全绿的。扫源码能在提交前就红，并且直接指着那一行字段声明。
 *
 * <h3>🔴 扫源码的守卫必须自带「不空转」的证明</h3>
 * 一条扫源码的断言有两种失败方式：<b>红了</b>（有人违规）与<b>假绿</b>（认法失效，
 * 扫描域悄悄变成空集）。后者更危险，因为它长得跟「一切正常」一模一样。
 * 所以每条都配了自检：{@link #beanNameIndexIsNotVacuous()}、
 * {@link #superTypeIndexIsNotVacuous()} 与 {@link #detectorStillCatchesTheOriginalBug()}。
 *
 * <h3>🔴 「撞名」不等于「撞坏」：判据是<b>可赋值</b>，不是<b>同名</b></h3>
 * 这条禁令看守的后果是 {@code BeanNotOfRequiredTypeException}，
 * 而它发生的条件是「按名字找到的那个 Bean，<b>不能赋值给</b>字段声明的类型」。
 * 于是有一种撞名是<b>故意的、也是必要的</b>：字段类型写接口、字段名写实现类的 Bean 名 ——
 * {@code @Resource private RatioCalculator unitPriceRatioCalculator;}。
 * 名字优先在这里不是事故而是<b>限定符</b>：qlzg 的六算子每个接口将来都会有
 * 多个实现（不同 {@code subject_type} 各一个，见 {@code QlzgRealEstateOperator}），
 * 到那天按类型注入会 {@code NoUniqueBeanDefinitionException}，
 * 而字段名是唯一的按名选择手段。
 * 🔴 所以 {@link #assignable} 会沿父类型表走一遍：占用者能赋值给声明类型就放行。
 * 而它对最初那个 bug <b>仍然报</b>—— {@code QlzgSubjectMapper} 与 {@code SubjectMapper}
 * 只是碰巧都 {@code extends BaseMapperX}，互相之间没有任何继承关系，
 * 「有共同父类」绝不能当成判据（这一条由 {@link #superTypeIndexIsNotVacuous()} 双向钉住）。
 *
 * <p>⚠️ 同理，<b>红得没道理的守卫比没有守卫更糟</b>：它会被下一个人「修」成
 * 把触发它的那段注释删掉，于是规则和它的理由一起消失。
 * {@link #stripComments} 存在的全部理由就是不让这件事发生 ——
 * {@code QlzgSubjectMapper} 的类注释里正写着那句出过事的
 * {@code @Resource private QlzgSubjectMapper subjectMapper;}（作为反面教材），
 * 不剔注释的话守卫会天天红在那段 javadoc 上。
 * 而 {@link #assignable} 是同一件事的另一半：不放行「接口 ← 实现」这一种撞名的话，
 * 守卫会天天红在 qlzg 引擎的核心接线上，下一个人删掉的就是整条禁令。
 *
 * @author 走进新时代
 */
public class QlzgResourceFieldNameGuardTest {

    /**
     * 会被 Spring 注册成 Bean 的类级注解
     *
     * <p>⚠️ 刻意<b>不含</b> {@code @MapperScan} 的推导逻辑，只认 {@code @Mapper} 本身：
     * 本仓的 Mapper 接口一律带 {@code @Mapper}（{@code EnlevMybatisAutoConfiguration} 的
     * {@code annotationClass = Mapper.class} 就是靠它筛的），认这一个注解等价于认全部 Mapper。
     */
    private static final Pattern STEREOTYPE = Pattern.compile(
            "^\\s*@(Mapper|Service|Component|Repository|RestController|Controller|Configuration)\\b(.*)$",
            Pattern.MULTILINE);

    /** {@code @Bean} 方法：方法名（或注解里的 name/value）也是 Bean 名，类型是它的<b>返回值</b> */
    private static final Pattern BEAN_METHOD = Pattern.compile(
            "@Bean\\b\\s*(?:\\(([^)]*)\\))?\\s*(?:@[\\w.]+\\s*(?:\\([^)]*\\))?\\s*)*"
                    + "public\\s+(?:static\\s+)?([\\w.<>,\\s\\[\\]?]+?)\\s+(\\w+)\\s*\\(");

    /** {@code @Resource} 字段声明（不含 setter —— 那种写法本仓没有） */
    private static final Pattern RESOURCE_FIELD = Pattern.compile(
            "@Resource\\b\\s*(?:\\(([^)]*)\\))?\\s*(?:@[\\w.]+\\s*(?:\\([^)]*\\))?\\s*)*"
                    + "private\\s+([\\w.<>,\\s\\[\\]?]+?)\\s+(\\w+)\\s*;");

    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);

    /** 顶层类型声明的头。🔴 只认与<b>文件名同名</b>的那一个，见 {@link #superTypes} */
    private static final Pattern TYPE_HEADER = Pattern.compile("\\b(?:class|interface|enum|record)\\s+(\\w+)");

    /** 声明头里的 {@code extends} / {@code implements} 关键字（{@code permits} 刻意不认，它不是父类型） */
    private static final Pattern SUPER_KEYWORD = Pattern.compile("\\b(?:extends|implements)\\b");

    @Test
    @DisplayName("🔴 qlzg 里默认名的 @Resource 字段，字段名没有被【别的类型】占为 Bean 名")
    void resourceFieldNamesAreNotClaimedByAnotherType() {
        SourceIndex index = sourceIndex(mainSources(repoRoot()));
        assertTrue(index.beanNames().size() > 300,
                "只认出 " + index.beanNames().size() + " 个 Bean 名，认法或扫描域失效了 —— "
                        + "索引一空，下面那条禁令就自动全绿");

        List<Injection> injections = new ArrayList<>();
        for (Path file : mainSources(repoRoot().resolve("enlev-module-qlzg"))) {
            injections.addAll(collectResourceFields(relativize(file), stripComments(readText(file))));
        }
        assertTrue(injections.size() > 20,
                "只认出 " + injections.size() + " 处 @Resource 注入，qlzg 的扫描域不对");

        List<String> offenders = new ArrayList<>();
        for (Injection injection : injections) {
            BeanOwner owner = index.beanNames().get(injection.fieldName());
            if (owner == null || owner.typeName().equals(injection.typeName())
                    || assignable(injection.typeName(), owner.typeName(), index.superTypes())) {
                // 没人占这个名字；或占它的正是同一个类型；或占它的那个类<b>就是</b>声明类型的实现
                // —— 三种都不会注入错，详见 assignable 的注释
                continue;
            }
            offenders.add(injection.where() + "  @Resource " + injection.typeName() + " " + injection.fieldName()
                    + ";\n        这个 Bean 名已经被 " + owner.declaredIn() + " 占住了，"
                    + "而那个 Bean 的类型是 " + owner.typeName());
        }
        assertTrue(offenders.isEmpty(),
                "🔴 @Resource 是按【名字】优先的，这些字段会注入到别的模块那个同名 Bean 上，"
                        + "类型对不上 → BeanNotOfRequiredTypeException → 应用起不来：\n    "
                        + String.join("\n    ", offenders)
                        + "\n    改法：把字段名改成与类型一致（qlzgXxx），或者写 @Resource(name = \"...\")。"
                        + " 详见 QlzgSubjectMapper 的类注释");
    }

    /**
     * 自检：Bean 名索引<b>确实</b>认得出 {@code subjectMapper} 属于 system 的那个 Mapper
     *
     * <p>🔴 没有这一条，上面那个 {@code size() > 300} 只能证明「索引不是空的」，
     * 证明不了「索引认得对的形状」—— 比如 {@link #STEREOTYPE} 少写一个 {@code @Mapper}，
     * 索引里照样有几百个 {@code @Service}，数量下限过得去，而 Mapper 一个都不在，
     * 于是最初那个 bug 从此再也抓不到，且<b>没有任何迹象</b>。
     */
    @Test
    @DisplayName("自检 —— Bean 名索引认得出 system.SubjectMapper 占着 subjectMapper")
    void beanNameIndexIsNotVacuous() {
        Map<String, BeanOwner> beanNames = sourceIndex(mainSources(repoRoot())).beanNames();

        BeanOwner subject = beanNames.get("subjectMapper");
        assertEquals("cn.enlev.ainb.module.system.dal.mysql.permission.SubjectMapper",
                subject == null ? null : subject.declaredIn(),
                "索引里没有 system 的 SubjectMapper，认法失效了：@Mapper 是不是没被 STEREOTYPE 匹配上？");
        assertEquals("SubjectMapper", subject.typeName());

        BeanOwner qlzgSubject = beanNames.get("qlzgSubjectMapper");
        assertEquals("cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectMapper",
                qlzgSubject == null ? null : qlzgSubject.declaredIn(),
                "索引里没有 qlzg 的 QlzgSubjectMapper，同上");

        // 🔴 @Bean 方法那条路也得自检一次：它的类型是【返回值】，不是声明类。
        //    认错了这一处，守卫会对一批合法注入天天误报（见 BeanOwner 的注释）
        BeanOwner interceptor = beanNames.get("mybatisPlusInterceptor");
        assertEquals("MybatisPlusInterceptor", interceptor == null ? null : interceptor.typeName(),
                "@Bean 方法的类型应当取返回值简名，而不是声明它的配置类");
    }

    /**
     * 自检：父类型表<b>两个方向</b>都认得对
     *
     * <p>🔴 这一条看守的是 {@link #assignable} 这个「放行口子」本身。
     * 放行口子有两个失败方向，缺一不可：
     * <ul>
     *   <li><b>该放的没放</b>（{@code RatioCalculator} ← {@code UnitPriceRatioCalculator}）——
     *       守卫会对 qlzg 引擎的核心接线方式天天误报，而红得没道理的守卫会被下一个人删掉，
     *       连同它守的 {@code subjectMapper} 那条规则一起；</li>
     *   <li><b>不该放的放了</b>（{@code QlzgSubjectMapper} ← {@code SubjectMapper}）——
     *       这就是最初那个 bug。两个 Mapper 都 {@code extends BaseMapperX}，
     *       所以「有共同父类」绝不能当成可赋值的判据；
     *       一个恒返回 {@code true} 的 {@code assignable} 会让整条禁令失效，
     *       而它的数量下限（{@code > 300}）照样过得去。</li>
     * </ul>
     */
    @Test
    @DisplayName("自检 —— 父类型表放得开「接口←实现」、也拦得住「两个同名后缀的 Mapper」")
    void superTypeIndexIsNotVacuous() {
        Map<String, Set<String>> superTypes = sourceIndex(mainSources(repoRoot())).superTypes();
        assertTrue(superTypes.size() > 300,
                "只认出 " + superTypes.size() + " 个类型的父类型，认法或扫描域失效了 —— "
                        + "这张表一空，assignable 恒为假，守卫退化成加它之前的样子");

        // ① 该放的：qlzg 引擎按「接口做字段类型、实现类的 Bean 名做字段名」接线，
        //    那是多实现（不同品类各一个）之下唯一的按名选择手段
        assertTrue(assignable("RatioCalculator", "UnitPriceRatioCalculator", superTypes),
                "UnitPriceRatioCalculator implements RatioCalculator —— 认不出来的话，"
                        + "四个 ValuationMethod 里那六处按实现名限定的注入会被天天误报");
        assertTrue(assignable("CostBasisResolver", "BuildingCostBasisResolver", superTypes));
        assertTrue(assignable("AdjustmentChain", "RealEstateAdjustmentChain", superTypes));
        // 隔一层的（父类的父类）也要认得：QlzgRealEstateOperator implements QlzgOperator
        assertTrue(assignable("QlzgOperator", "UnitPriceRatioCalculator", superTypes),
                "父类型要【传递】着走：UnitPriceRatioCalculator → QlzgRealEstateOperator → QlzgOperator。"
                        + "只认直接父类型的话，凡是从抽象基类继承来的接口都会漏");

        // ② 不该放的：最初那个 bug 的两边
        assertFalse(assignable("QlzgSubjectMapper", "SubjectMapper", superTypes),
                "🔴 这两个 Mapper 都 extends BaseMapperX，但互相之间没有任何继承关系 —— "
                        + "认成可赋值就等于把最初那个 bug 放过去了");
        assertFalse(assignable("SubjectMapper", "QlzgSubjectMapper", superTypes), "反方向同上");
        assertTrue(assignable("BaseMapperX", "SubjectMapper", superTypes),
                "SubjectMapper extends BaseMapperX —— 正方向应当成立");
        assertFalse(assignable("SubjectMapper", "BaseMapperX", superTypes),
                "反方向不成立：父类型表是【有向】的。认成无向的话，"
                        + "任何两个有共同父类的类型都会互相「可赋值」，禁令整个失效");
    }

    /**
     * 自检：把当年出事的那行原样喂回去，探测器<b>必须</b>报出来
     *
     * <p>🔴 这条是把「守卫抓得到真 bug」变成一个<b>可执行</b>的事实，
     * 而不是写在注释里的自信。{@link #RESOURCE_FIELD} 那个正则只要哪天被人「顺手简化」
     * 成不认多行、或不认字段上还有别的注解（{@code @Resource} 下面跟一个 {@code @Lazy}），
     * 这条就会红 —— 而它是拿真出过事的那段代码当输入的。
     */
    @Test
    @DisplayName("自检 —— 探测器仍然抓得住当初那个 subjectMapper")
    void detectorStillCatchesTheOriginalBug() {
        String snippet = """
                package cn.enlev.ainb.module.qlzg.service.subject;

                /**
                 * 类注释里写着反面教材：@Resource private QlzgSubjectMapper subjectMapper;
                 * 这一行在注释里，守卫【不许】把它算成违规。
                 */
                @Service
                public class QlzgSubjectServiceImpl {

                    @Resource
                    @Lazy
                    private QlzgSubjectMapper subjectMapper;

                    @Resource
                    private QlzgMaterialMapper materialMapper;

                    @Resource(name = "whateverMapper")
                    private QlzgSubjectMapper explicitlyNamed;
                }
                """;
        List<Injection> found = collectResourceFields("snippet", stripComments(snippet));

        List<String> names = found.stream().map(Injection::fieldName).toList();
        assertEquals(List.of("subjectMapper", "materialMapper"), names,
                "注释里那句不该被抓到；@Resource(name = ...) 显式指定了名字、也不该被抓到；"
                        + "字段上多挂一个 @Lazy 不该让探测器漏掉");

        // 再走一遍真实索引，确认这一处会被判为违规
        SourceIndex index = sourceIndex(mainSources(repoRoot()));
        Injection offender = found.get(0);
        assertEquals("subjectMapper", offender.fieldName());
        BeanOwner owner = index.beanNames().get(offender.fieldName());
        assertEquals("SubjectMapper", owner == null ? null : owner.typeName(),
                "探测器认出了字段，但索引里没有那个占用者 —— 两边对不上，守卫会假绿");
        assertNotEquals(owner.typeName(), offender.typeName(),
                "两边类型居然一样，那这一处就不算违规，本自检的前提塌了");
        // 🔴 还要过一遍 assignable 那个放行口子：它是主断言里第三个 continue 条件，
        //    不在这里走一遍的话，「口子被改宽了」这件事只有 superTypeIndexIsNotVacuous
        //    那几条孤立的断言在看，而它们与主断言之间没有任何联系
        assertFalse(assignable(offender.typeName(), owner.typeName(), index.superTypes()),
                "assignable 把最初那个 bug 放过去了 —— 主断言会对它 continue，守卫从此假绿");
    }

    // ==================== Bean 名索引与父类型表 ====================

    /**
     * 一个 Bean 名是谁占的
     *
     * @param declaredIn 声明它的那个类（报错时给人看的位置）
     * @param typeName   它<b>是什么类型</b> —— 类级注解那种就是类自己的简名；
     *                   {@code @Bean} 方法那种是<b>返回值的简名</b>，不是声明类的简名。
     *                   🔴 这两者必须分开：{@code EnlevMybatisAutoConfiguration#mybatisPlusInterceptor}
     *                   这个 Bean 的类型是 {@code MybatisPlusInterceptor}，
     *                   拿声明类去比会把一处合法的 {@code @Resource private MybatisPlusInterceptor
     *                   mybatisPlusInterceptor;} 误判成违规 —— 而红得没道理的守卫会被下一个人直接删掉
     */
    private record BeanOwner(String declaredIn, String typeName) {
    }

    /**
     * 一趟扫完源码得到的两张表
     *
     * @param beanNames  Bean 名 → 占用者
     * @param superTypes 类型简名 → 它<b>直接</b>声明的父类型简名（{@code extends} 与 {@code implements} 合在一起）。
     *                   🔴 只存直接父类型，传递关系由 {@link #assignable} 在查的时候走 ——
     *                   建表时就展开的话，一张几千个类型的表会变成几万条边，
     *                   而其中绝大多数一辈子查不到一次
     */
    private record SourceIndex(Map<String, BeanOwner> beanNames, Map<String, Set<String>> superTypes) {
    }

    /**
     * 🔴 两张表<b>必须一趟扫完</b>：全仓主源码两千多个文件，
     * 分两趟就是两遍读盘 + 两遍剔注释，而这条守卫已经在 1.8 秒量级上了
     */
    private static SourceIndex sourceIndex(List<Path> sources) {
        Map<String, BeanOwner> beanNames = new LinkedHashMap<>();
        Map<String, Set<String>> superTypes = new LinkedHashMap<>();
        for (Path file : sources) {
            String text = stripComments(readText(file));
            String pkg = packageOf(text);
            String simple = fileNameWithoutExtension(file);
            String fqcn = pkg.isEmpty() ? simple : pkg + "." + simple;

            Matcher stereotype = STEREOTYPE.matcher(text);
            if (stereotype.find()) {
                beanNames.putIfAbsent(explicitName(stereotype.group(2), decapitalize(simple)),
                        new BeanOwner(fqcn, simple));
            }
            Matcher beanMethod = BEAN_METHOD.matcher(text);
            while (beanMethod.find()) {
                beanNames.putIfAbsent(explicitName(beanMethod.group(1), beanMethod.group(3)),
                        new BeanOwner(fqcn + "#" + beanMethod.group(3),
                                simpleName(stripGenerics(beanMethod.group(2)))));
            }
            superTypes.computeIfAbsent(simple, key -> new LinkedHashSet<>())
                    .addAll(directSuperTypes(text, simple));
        }
        return new SourceIndex(beanNames, superTypes);
    }

    /**
     * 一个类型<b>直接</b>声明的父类型简名
     *
     * <p>🔴 只认与文件名同名的那一个声明（= 顶层类型）：
     * 嵌套类型的父类型对 {@link #assignable} 没有用处（占用者一律是顶层类，
     * {@code BeanOwner#declaredIn} 就是包名 + 文件名），
     * 而把嵌套类型的父类型并进同名顶层类型的表里会<b>凭空多出边</b> ——
     * 多出来的边只会让 {@code assignable} 更容易返回真，也就是更容易放过违规。
     *
     * <p>🔴 同名类型（不同包里两个 {@code FileMapper}）在这里<b>取并集</b>。
     * 这是刻意选的宽松方向：取「先到先得」的话，被覆盖掉的那一个的所有子类
     * 都会因为查不到父类型而被报成违规，而那种误报<b>看不出是重名造成的</b>。
     * 并集的代价是「两个同名类型里只要有一个可赋值就放行」——
     * 而放行还需要名字真的对得上，所以误放的条件比重名本身苛刻得多。
     */
    private static Set<String> directSuperTypes(String text, String simpleName) {
        Matcher header = TYPE_HEADER.matcher(text);
        while (header.find()) {
            if (!header.group(1).equals(simpleName)) {
                continue;
            }
            int brace = bodyBrace(text, header.end());
            if (brace < 0) {
                return Set.of();
            }
            return superTypesOf(eraseGenerics(text.substring(header.end(), brace)));
        }
        return Set.of();
    }

    /**
     * 从类型名之后扫到<b>类体的那个</b> {@code &#123;}，找不到返回 {@code -1}
     *
     * <p>🔴 要跳过两种嵌套：{@code record Foo(int a, Set&lt;String&gt; b) implements Bar &#123;}
     * 的参数表里的括号，与 {@code class Foo&lt;T extends Bar&gt; extends Base&lt;T&gt; &#123;}
     * 的类型参数里的尖括号。不跳尖括号的话，{@code T extends Bar} 里那个 {@code extends}
     * 会被当成父类型声明，于是<b>每一个带界泛型的类</b>都会多认一个假父类型 ——
     * 而 {@code BaseMapperX<T>} 恰好就是这种形状
     */
    private static int bodyBrace(String text, int from) {
        int parens = 0;
        int angles = 0;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '(' -> parens++;
                case ')' -> parens--;
                case '<' -> angles++;
                case '>' -> angles = Math.max(0, angles - 1);
                case '{' -> {
                    if (parens == 0 && angles == 0) {
                        return i;
                    }
                }
                default -> {
                }
            }
        }
        return -1;
    }

    /** 把成对的 {@code <…>} 连同内容一起删掉。只在<b>声明头</b>里用（那里不会有 {@code a < b} 这种表达式） */
    private static String eraseGenerics(String header) {
        StringBuilder out = new StringBuilder(header.length());
        int angles = 0;
        for (int i = 0; i < header.length(); i++) {
            char c = header.charAt(i);
            if (c == '<') {
                angles++;
            } else if (c == '>') {
                angles = Math.max(0, angles - 1);
            } else if (angles == 0) {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * 从<b>已经擦掉泛型</b>的声明头里取出 {@code extends} / {@code implements} 后面的类型简名
     *
     * <p>🔴 按关键字的<b>位置</b>切段，不用 {@code ([\w.,\s]+)} 一把抓：
     * 那个字符类里含 {@code \s} 与 {@code \w}，会把 {@code extends Base implements I}
     * 整段吞成 {@code "Base implements I"}，于是「implements」这个单词本身
     * 会被当成一个父类型名收进表里。
     */
    private static Set<String> superTypesOf(String header) {
        Matcher keyword = SUPER_KEYWORD.matcher(header);
        List<Integer> starts = new ArrayList<>(2);
        List<Integer> ends = new ArrayList<>(2);
        while (keyword.find()) {
            starts.add(keyword.start());
            ends.add(keyword.end());
        }
        Set<String> into = new LinkedHashSet<>();
        for (int i = 0; i < ends.size(); i++) {
            int to = i + 1 < starts.size() ? starts.get(i + 1) : header.length();
            for (String part : header.substring(ends.get(i), to).split(",")) {
                String type = part.trim();
                if (!type.isEmpty()) {
                    into.add(type.substring(type.lastIndexOf('.') + 1));
                }
            }
        }
        return into;
    }

    /**
     * 占住这个 Bean 名的那个类型，能不能赋值给字段声明的类型
     *
     * <p>🔴 这一条是本守卫<b>唯一</b>的放行口子，它对应一种真实且必要的接线方式：
     * <b>字段类型写接口、字段名写实现类的 Bean 名</b>。
     * {@code @Resource} 是名字优先的，所以字段名在这里不是「一个碰巧撞车的名字」，
     * 而是<b>限定符</b> —— 它说的是「六个算子实现里我要房地产那一个」。
     * qlzg 引擎的六处算子注入全是这个形状
     * （{@code @Resource private RatioCalculator unitPriceRatioCalculator;}），
     * 而 {@code RatioCalculator} 的类注释明写它后续还有
     * {@code MultipleRatioCalculator}(I15) 与 {@code FinancialNormalizationCalculator}(I14) 两个实现：
     * 到那天，按类型注入会直接 {@code NoUniqueBeanDefinitionException}，
     * 而把字段名改成 {@code ratioCalculator}（守卫提示的第一个改法）
     * 恰好会把「按名选择」这个唯一的区分手段删掉。
     *
     * <p>🔴 判据是<b>可赋值</b>，不是「有共同父类」：
     * {@code QlzgSubjectMapper} 与 {@code SubjectMapper} 都 {@code extends BaseMapperX}，
     * 而它们互相不可赋值 —— 那正是最初那个 bug。
     * 见 {@link #superTypeIndexIsNotVacuous()} 里两个方向各自的断言。
     *
     * <p>⚠️ 走的是<b>简名</b>而不是全限定名，所以两个不同包里的同名类型会被当成一个。
     * 这会让 {@code assignable} 偏宽松（更容易放行），代价已经在
     * {@link #directSuperTypes} 的注释里算过了；
     * 要严格就得在测试里写一个带 import 解析的 Java 类型求解器，
     * 那远超一条源码卫生守卫该有的体量。
     */
    private static boolean assignable(String declaredType, String ownerType,
                                      Map<String, Set<String>> superTypes) {
        Set<String> visited = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(ownerType);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (!visited.add(current) || visited.size() > 64) {
                // 前者防环（Java 里不可能，但解析噪声可能造出来），后者防表被污染时扫爆
                continue;
            }
            Set<String> parents = superTypes.getOrDefault(current, Set.of());
            if (parents.contains(declaredType)) {
                return true;
            }
            queue.addAll(parents);
        }
        return false;
    }

    /** 注解里写了 {@code ("foo")} 或 {@code (name = "foo")} 就用它，否则用推导出来的名字 */
    private static String explicitName(String annotationArgs, String fallback) {
        if (annotationArgs == null) {
            return fallback;
        }
        Matcher m = Pattern.compile("\"([^\"]+)\"").matcher(annotationArgs);
        return m.find() ? m.group(1) : fallback;
    }

    private static String decapitalize(String simpleName) {
        return simpleName.substring(0, 1).toLowerCase() + simpleName.substring(1);
    }

    private static String simpleName(String type) {
        String noGeneric = stripGenerics(type);
        int at = noGeneric.lastIndexOf('.');
        return at < 0 ? noGeneric : noGeneric.substring(at + 1);
    }

    private static String stripGenerics(String type) {
        String trimmed = type.trim().replaceAll("\\s+", "");
        int generic = trimmed.indexOf('<');
        return generic < 0 ? trimmed : trimmed.substring(0, generic);
    }

    // ==================== @Resource 字段 ====================

    private record Injection(String where, String typeName, String fieldName) {
    }

    private static List<Injection> collectResourceFields(String where, String text) {
        List<Injection> found = new ArrayList<>();
        Matcher m = RESOURCE_FIELD.matcher(text);
        while (m.find()) {
            String args = m.group(1);
            if (args != null && args.contains("name")) {
                continue; // 显式指定了 Bean 名，名字优先那一套伤不到它
            }
            String type = m.group(2);
            found.add(new Injection(where + ":" + lineOf(text, m.start()),
                    simpleName(type), m.group(3)));
        }
        return found;
    }

    private static int lineOf(String text, int offset) {
        int line = 1;
        for (int i = 0; i < offset && i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    // ==================== 文件与文本 ====================

    private static String packageOf(String text) {
        Matcher m = PACKAGE.matcher(text);
        return m.find() ? m.group(1) : "";
    }

    private static String fileNameWithoutExtension(Path file) {
        String name = file.getFileName().toString();
        return name.substring(0, name.length() - ".java".length());
    }

    /** 给定目录（模块或仓库根）下所有 {@code src/main/java} 里的 .java，排除 target */
    private static List<Path> mainSources(Path root) {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .filter(p -> !hasSegment(p, "target"))
                    .filter(p -> hasSegment(p, "main"))
                    .filter(p -> hasSegment(p, "java"))
                    .forEach(files::add);
        } catch (IOException e) {
            fail("扫不动 " + root.toAbsolutePath() + "：" + e
                    + "。扫失败必须大声报错 —— 静默返回空列表会让禁令假绿");
        }
        assertTrue(files.size() > 50, "只扫到 " + files.size() + " 个源文件，根目录认错了：" + root);
        return files;
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读不出 " + file.toAbsolutePath() + "：" + e
                    + "。读失败必须大声报错，不能静默跳过 —— 跳过就等于那个文件从此无人看守");
        }
    }

    private static boolean hasSegment(Path path, String segment) {
        for (Path part : path) {
            if (part.toString().equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static String relativize(Path file) {
        return repoRoot().relativize(file.toAbsolutePath()).toString().replace('\\', '/');
    }

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>🔴 找不到就 {@code fail}，绝不退化成「只扫本模块」——
     * 这条禁令要看守的正是<b>别的模块</b>占用了什么名字，缩小到本模块就等于自欺。
     */
    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++, dir = dir.getParent()) {
            if (!Files.isRegularFile(dir.resolve("pom.xml"))) {
                continue;
            }
            try (Stream<Path> children = Files.list(dir)) {
                long modules = children.filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("enlev-module-"))
                        .count();
                if (modules >= 5) {
                    return dir;
                }
            } catch (IOException ignored) {
                // 这一层读不动就继续向上，最终由下面的 fail 兜住
            }
        }
        return fail("从 " + Paths.get("").toAbsolutePath() + " 向上 8 层都没找到仓库根"
                + "（认法：有 pom.xml 且直接子目录里 ≥5 个 enlev-module-*）");
    }

    /**
     * 把注释替换成<b>等长</b>的空白，字符串与字符字面量原样留下
     *
     * <p>与 {@code MeteringAppendOnlyGuardTest} 里那一份逐行一致（两份拷贝是刻意的：
     * 两个模块互不依赖，为一个工具方法建公共测试构件不值得）。
     *
     * <p>🔴 替成等长空白而不是删掉，是为了<b>行号与列号都仍然对得上</b>：
     * 报错信息里的 {@code 文件:行号} 要能直接点过去。换行原样保留，其余一律替成空格。
     */
    private static String stripComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            boolean slash = c == '/' && i + 1 < text.length();
            if (slash && text.charAt(i + 1) == '/') {
                while (i < text.length() && text.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (slash && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                end = end < 0 ? text.length() : end + 2;
                for (; i < end; i++) {
                    out.append(text.charAt(i) == '\n' ? '\n' : ' ');
                }
            } else if (c == '"' || c == '\'') {
                i = copyLiteral(out, text, i);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /**
     * 原样抄一个字符串 / 字符字面量（含两端引号），返回抄完之后的位置
     *
     * <p>🔴 必须整段跳过：{@code "http://x"} 里的 {@code //} 不是行注释的开始。
     * 不跳的话，一个 URL 就能把它后面半份文件全当成注释剔掉 ——
     * 而剔掉之后守卫只会<b>变绿</b>，没人会发现。
     */
    private static int copyLiteral(StringBuilder out, String text, int from) {
        char quote = text.charAt(from);
        if (quote == '"' && text.startsWith("\"\"\"", from)) {
            int end = text.indexOf("\"\"\"", from + 3);
            end = end < 0 ? text.length() : end + 3;
            out.append(text, from, end);
            return end;
        }
        out.append(quote);
        int i = from + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            out.append(c);
            i++;
            if (c == '\\') {
                if (i < text.length()) {
                    out.append(text.charAt(i));
                    i++;
                }
            } else if (c == quote || c == '\n') {
                break;
            }
        }
        return i;
    }

}
