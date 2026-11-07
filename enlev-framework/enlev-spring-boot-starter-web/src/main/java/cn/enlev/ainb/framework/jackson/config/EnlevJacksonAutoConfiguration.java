package cn.enlev.ainb.framework.jackson.config;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.common.util.json.databind.NumberSerializer;
import cn.enlev.ainb.framework.common.util.json.databind.TimestampLocalDateTimeDeserializer;
import cn.enlev.ainb.framework.common.util.json.databind.TimestampLocalDateTimeSerializer;
import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateDeserializer;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalTimeDeserializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateSerializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalTimeSerializer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.context.annotation.Bean;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

@AutoConfiguration(after = JacksonAutoConfiguration.class)
@Slf4j
public class EnlevJacksonAutoConfiguration {

    /**
     * 🔴 {@code LocalDate} / {@code LocalTime} 的序列化器<b>必须显式给 formatter</b>，不能用 {@code INSTANCE}
     *
     * <p>{@code application.yaml} 里有 {@code spring.jackson.serialization.write-dates-as-timestamps: true}
     * ——那是上游为 {@code java.util.Date} 设的（{@code createTime} 之类要出 epoch millis）。
     * 而 jsr310 的 {@code JSR310FormattedSerializerBase#useTimestamp} 判的是
     * {@code _formatter == null && provider.isEnabled(WRITE_DATES_AS_TIMESTAMPS)}：
     * {@code INSTANCE} 走无参构造、{@code _formatter} 是 null，于是那个开关<b>连带把
     * {@code LocalDate} 切成了数组分支</b>，{@code 2026-10-01} 出去是 {@code [2026,10,1]}。
     * 给了 formatter 就恒走字符串分支，与那个开关无关（已用 {@code javap} 核对字节码，
     * 判据在基类而不是 {@code LocalDateSerializer} 自己身上）。
     *
     * <p>⚠️ 上游从没暴露这件事，是因为它的 RespVO 里<b>一个 {@code LocalDate} 都没有</b>
     * （一律 {@code LocalDateTime} + 下面那个自定义时间戳序列化器，而后者不看这个开关）。
     * qlzg 是第一个把 {@code LocalDate} 放进 RespVO 的模块（{@code QlzgProjectRespVO#baseDate} /
     * {@code #reportDate}、{@code QlzgMaterialPrepareRespVO#batchDate}），一放就中招：
     * 前端把 {@code [2026,10,1]} 塞进 {@code el-date-picker}（它要的是字符串），
     * <b>必填的「评估基准日」显示成空的</b>，而库里明明有值、接口也是 200。
     *
     * <p>🔴 <b>不要去改那个 {@code write-dates-as-timestamps}</b>：它会连带改掉全仓
     * {@code java.util.Date} 的形态（{@code createTime} 从 epoch millis 变成 ISO 串），
     * 而前端每一张列表页的时间列都是按毫秒数格式化的。改这一处（序列化器）影响面只有
     * {@code LocalDate} / {@code LocalTime}，且是<b>向后兼容</b>的：{@code LocalDateDeserializer}
     * 本来就同时吃字符串与数组，所以还在发数组的老客户端不会因此报错。
     *
     * <p>📌 下面两个 Bean 是<b>同一件事的两份拷贝</b>（customizer 与 Module bean），
     * Boot 两条路都会走、后注册的 Module bean 生效。今天两份内容相同所以看不出差别，
     * 但要改就<b>两份一起改</b>——只改一份的话，生效的是哪一份取决于注册顺序，
     * 排查起来像「改了没效果」。
     */
    private static final LocalDateSerializer LOCAL_DATE_SERIALIZER =
            new LocalDateSerializer(DateTimeFormatter.ISO_LOCAL_DATE);
    private static final LocalTimeSerializer LOCAL_TIME_SERIALIZER =
            new LocalTimeSerializer(DateTimeFormatter.ISO_LOCAL_TIME);

    /**
     * 从 Builder 源头定制（关键：使用 *ByType，避免 handledType 要求）
     */
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer ldtEpochMillisCustomizer() {
        return builder -> builder
                // Long -> Number
                .serializerByType(Long.class, NumberSerializer.INSTANCE)
                .serializerByType(Long.TYPE, NumberSerializer.INSTANCE)
                // LocalDate / LocalTime —— 恒出 ISO 串，见上面 LOCAL_DATE_SERIALIZER 的注释
                .serializerByType(LocalDate.class, LOCAL_DATE_SERIALIZER)
                .deserializerByType(LocalDate.class, LocalDateDeserializer.INSTANCE)
                .serializerByType(LocalTime.class, LOCAL_TIME_SERIALIZER)
                .deserializerByType(LocalTime.class, LocalTimeDeserializer.INSTANCE)
                // LocalDateTime < - > EpochMillis
                .serializerByType(LocalDateTime.class, TimestampLocalDateTimeSerializer.INSTANCE)
                .deserializerByType(LocalDateTime.class, TimestampLocalDateTimeDeserializer.INSTANCE);
    }

    /**
     * 以 Bean 形式暴露 Module（Boot 会自动注册到所有 ObjectMapper）
     */
    @Bean
    public Module timestampSupportModuleBean() {
        SimpleModule m = new SimpleModule("TimestampSupportModule");
        // Long -> Number，避免前端精度丢失
        m.addSerializer(Long.class, NumberSerializer.INSTANCE);
        m.addSerializer(Long.TYPE, NumberSerializer.INSTANCE);
        // LocalDate / LocalTime —— 与上面那个 customizer 保持逐字一致
        m.addSerializer(LocalDate.class, LOCAL_DATE_SERIALIZER);
        m.addDeserializer(LocalDate.class, LocalDateDeserializer.INSTANCE);
        m.addSerializer(LocalTime.class, LOCAL_TIME_SERIALIZER);
        m.addDeserializer(LocalTime.class, LocalTimeDeserializer.INSTANCE);
        // LocalDateTime < - > EpochMillis
        m.addSerializer(LocalDateTime.class, TimestampLocalDateTimeSerializer.INSTANCE);
        m.addDeserializer(LocalDateTime.class, TimestampLocalDateTimeDeserializer.INSTANCE);
        return m;
    }

    /**
     * 初始化全局 JsonUtils，直接使用主 ObjectMapper
     */
    @Bean
    @SuppressWarnings("InstantiationOfUtilityClass")
    public JsonUtils jsonUtils(ObjectMapper objectMapper) {
        JsonUtils.init(objectMapper);
        log.debug("[init][初始化 JsonUtils 成功]");
        return new JsonUtils();
    }

}
