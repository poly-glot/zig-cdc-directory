package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TelemetryTest {

    private static final JsonNode PAYLOAD = JsonMapper.shared().readTree("""
            {"resourceMetrics":[{"scopeMetrics":[{"scope":{"name":"zig-cdc"},"metrics":[
            {"name":"cdc.events","unit":"{event}","sum":{"dataPoints":[{"asInt":"9"}]}},
            {"name":"cdc.replication.lag","unit":"s","gauge":{"dataPoints":[
            {"timeUnixNano":"1798560000000000000","asInt":"3"}]}}]}]}]}""");

    @Test
    void readsTheReplicationLagGauge() {
        assertThat(Telemetry.lagOf(PAYLOAD)).hasValue(3);
    }

    @Test
    void aPayloadWithoutTheGaugeHasNoLag() {
        assertThat(Telemetry.lagOf(JsonMapper.shared().readTree("{}"))).isEmpty();
    }

    @Test
    void theLagIsKnownForFiveSecondsAfterItArrived() {
        var now = new AtomicReference<>(Instant.EPOCH);
        var telemetry = new Telemetry(now::get);
        telemetry.metrics(PAYLOAD);

        now.set(Instant.EPOCH.plusSeconds(5));
        assertThat(telemetry.behindSeconds()).isEqualTo(3);

        now.set(Instant.EPOCH.plusMillis(5_001));
        assertThat(telemetry.behindSeconds()).isNull();
    }

    @Test
    void reportsNothingBeforeTheConnectorHasSpoken() {
        assertThat(new Telemetry().behindSeconds()).isNull();
    }
}
