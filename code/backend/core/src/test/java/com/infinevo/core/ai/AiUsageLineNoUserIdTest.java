package com.infinevo.core.ai;

import static net.logstash.logback.argument.StructuredArguments.kv;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * W-114.24 spec, the field table: the usage lines carry "No user id". Outside local runs the JSON encoder copies the
 * request's {@code userId} from the logging context onto every line, so the lines are written through
 * {@link AiUsageRecorder#withoutUserId}. This reads the logging context each event was written with.
 */
class AiUsageLineNoUserIdTest {

    private ListAppender<ILoggingEvent> appender;
    private Logger usage;

    @BeforeEach
    void setUp() {
        usage = (Logger) LoggerFactory.getLogger(AiUsageRecorder.LOGGER);
        appender = new ListAppender<>();
        appender.start();
        usage.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        usage.detachAppender(appender);
        MDC.clear();
    }

    @Test
    @DisplayName("a usage line written during a signed-in request has no userId; the request keeps it afterwards")
    void usageLine_hasNoUserId_andItIsPutBack() {
        String userId = UUID.randomUUID().toString();
        MDC.put(MdcLoggingContext.USER_ID_KEY, userId);
        MDC.put("tenantId", "t-1");

        AiUsageRecorder.withoutUserId(() -> usage.info("ai_request", kv("outcome", "ANSWERED")));

        assertThat(appender.list).hasSize(1);
        ILoggingEvent line = appender.list.get(0);
        assertThat(line.getMDCPropertyMap()).doesNotContainKey(MdcLoggingContext.USER_ID_KEY);
        assertThat(line.getMDCPropertyMap()).containsEntry("tenantId", "t-1");
        assertThat(line.getMDCPropertyMap().values()).doesNotContain(userId);
        assertThat(MDC.get(MdcLoggingContext.USER_ID_KEY)).isEqualTo(userId);
    }

    @Test
    @DisplayName("the id is put back when the line throws, and nothing is added when there was none")
    void restoredOnFailure_andNothingAddedWithoutOne() {
        String userId = UUID.randomUUID().toString();
        MDC.put(MdcLoggingContext.USER_ID_KEY, userId);
        try {
            AiUsageRecorder.withoutUserId(() -> {
                throw new IllegalStateException("appender failed");
            });
        } catch (IllegalStateException expected) {
            // the line failed; the request's context must be as it was
        }
        assertThat(MDC.get(MdcLoggingContext.USER_ID_KEY)).isEqualTo(userId);

        MDC.clear();
        AiUsageRecorder.withoutUserId(() -> usage.warn("ai_cap_80", kv("used", 4)));
        assertThat(MDC.get(MdcLoggingContext.USER_ID_KEY)).isNull();
        assertThat(appender.list.get(appender.list.size() - 1).getMDCPropertyMap())
                .doesNotContainKey(MdcLoggingContext.USER_ID_KEY);
    }
}
