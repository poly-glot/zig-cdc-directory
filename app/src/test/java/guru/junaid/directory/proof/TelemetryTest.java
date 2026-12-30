package guru.junaid.directory.proof;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TelemetryTest {

    @Test
    void readsTheReplicationLagGauge() {
        var payload = JsonMapper.shared().readTree("""
                {"resourceMetrics":[{"scopeMetrics":[{"scope":{"name":"zig-cdc"},"metrics":[
                {"name":"cdc.events","unit":"{event}","sum":{"dataPoints":[{"asInt":"9"}]}},
                {"name":"cdc.replication.lag","unit":"s","gauge":{"dataPoints":[
                {"timeUnixNano":"1798560000000000000","asInt":"3"}]}}]}]}]}""");

        assertThat(Telemetry.lagOf(payload)).hasValue(3);
    }

    @Test
    void aPayloadWithoutTheGaugeHasNoLag() {
        assertThat(Telemetry.lagOf(JsonMapper.shared().readTree("{}"))).isEmpty();
    }

    @Test
    void reportsNothingBeforeTheConnectorHasSpoken() {
        assertThat(new Telemetry().behindSeconds()).isNull();
    }
}
